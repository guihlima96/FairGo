package br.fairgo.driver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Deterministic unit tests for LocationResolver covering HOM-009.1 scenarios. */
public final class LocationResolverTest {
    private static final class FakeClient implements LocationResolver.ProviderClient {
        boolean fine = true;
        boolean coarse = true;
        boolean locationEnabled = true;
        boolean gpsEnabled = true;
        boolean networkEnabled = true;
        boolean showRationale = true;
        boolean gpsRequestResult = true;
        boolean networkRequestResult = true;
        LocationResolver.Sample lastKnownGps;
        LocationResolver.Sample lastKnownNetwork;
        final Map<String, Integer> activeGenerations = new HashMap<>();
        final Set<String> requestedProviders = new HashSet<>();
        int permissionRequests;
        int lastPermissionRequestCode;

        @Override public boolean hasFinePermission() { return fine; }
        @Override public boolean hasCoarsePermission() { return coarse; }
        @Override public boolean isLocationEnabled() { return locationEnabled; }
        @Override public boolean isProviderEnabled(String provider) {
            return LocationResolver.GPS.equals(provider) ? gpsEnabled : networkEnabled;
        }
        @Override public LocationResolver.Sample getLastKnown(String provider) {
            return LocationResolver.GPS.equals(provider) ? lastKnownGps : lastKnownNetwork;
        }
        @Override public boolean requestUpdates(String provider, int generation) {
            requestedProviders.add(provider);
            boolean ok = LocationResolver.GPS.equals(provider) ? gpsRequestResult : networkRequestResult;
            if (!ok) return false;
            activeGenerations.put(provider, generation);
            return true;
        }
        @Override public void removeUpdates(String provider) { activeGenerations.remove(provider); }
        @Override public void requestPermissions(int requestCode) {
            permissionRequests++;
            lastPermissionRequestCode = requestCode;
        }
        @Override public boolean shouldShowRationale() { return showRationale; }
    }

    private static final class ScheduledTask {
        final long runAtMs;
        final Runnable task;
        boolean cancelled;
        ScheduledTask(long runAtMs, Runnable task) {
            this.runAtMs = runAtMs;
            this.task = task;
        }
    }

    private static final class FakeScheduler implements LocationResolver.Scheduler {
        long nowNanos = 1_000_000_000_000L;
        long nowMs = 1_700_000_000_000L;
        final List<ScheduledTask> tasks = new ArrayList<>();
        final List<String> logs = new ArrayList<>();

        @Override public long elapsedRealtimeNanos() { return nowNanos; }
        @Override public long currentTimeMs() { return nowMs; }
        @Override public Runnable schedule(long delayMs, Runnable task) {
            ScheduledTask entry = new ScheduledTask(nowNanos / 1_000_000L + delayMs, task);
            tasks.add(entry);
            return () -> entry.cancelled = true;
        }
        @Override public void log(String event) { logs.add(event); }

        void advanceMs(long deltaMs) {
            nowNanos += deltaMs * 1_000_000L;
            nowMs += deltaMs;
            long currentMs = nowNanos / 1_000_000L;
            for (ScheduledTask t : new ArrayList<>(tasks)) {
                if (!t.cancelled && t.runAtMs <= currentMs) {
                    t.cancelled = true;
                    t.task.run();
                }
            }
        }
    }

    private static final class Recorder implements LocationResolver.Callback {
        final List<LocationResolver.Fix> fixes = new ArrayList<>();
        final List<LocationResolver.Issue> issues = new ArrayList<>();
        @Override public void onFix(LocationResolver.Fix fix) { fixes.add(fix); }
        @Override public void onFailure(LocationResolver.Issue issue) { issues.add(issue); }
        int total() { return fixes.size() + issues.size(); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static LocationResolver.Sample sample(FakeScheduler s, String provider, double lat, double lon, float acc, long ageMs) {
        return new LocationResolver.Sample(provider, lat, lon, true, acc, s.nowNanos - ageMs * 1_000_000L, s.nowMs - ageMs);
    }

    public static void main(String[] args) {
        LocationResolver.Policy policy = LocationResolver.Policy.defaults();

        // 1. GPS available with valid fix -> immediate PRECISE fix, no coordinates in logs.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(gen, sample(s, LocationResolver.GPS, -23.1901, -45.8861, 12.0f, 100));
            check(rec.fixes.size() == 1, "GPS fix expected");
            check(rec.fixes.get(0).category == LocationResolver.Category.PRECISE, "PRECISE category expected");
            check(!rec.fixes.get(0).approximate, "Must not be approximate");
            check(c.activeGenerations.isEmpty(), "All listeners must be removed");
            for (String log : s.logs) {
                check(!log.contains("-23.1901") && !log.contains("-45.8861"), "Coordinates must not appear in logs");
            }
        }

        // 2. GPS unavailable/disabled -> NETWORK responds immediately.
        {
            var c = new FakeClient();
            c.gpsEnabled = false;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(gen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 35.0f, 50));
            check(rec.fixes.size() == 1 && LocationResolver.NETWORK.equals(rec.fixes.get(0).provider), "Network fix expected");
        }

        // 3. GPS enabled but silent (HOM-009.1) -> NETWORK fallback after gpsGraceMs.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(gen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 80.0f, 50));
            check(rec.total() == 0, "Should wait briefly for GPS");
            s.advanceMs(policy.gpsGraceMs);
            check(rec.fixes.size() == 1 && LocationResolver.NETWORK.equals(rec.fixes.get(0).provider), "Fallback to network after grace");
            check(rec.fixes.get(0).category == LocationResolver.Category.LOW_ACCURACY, "80m accuracy should be LOW_ACCURACY");
        }

        // 4. Concurrent providers: NETWORK arrives first, GPS arrives within grace window -> GPS wins.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            int gpsGen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 90.0f, 50));
            s.advanceMs(1000);
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.191, -45.881, 8.0f, 20));
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.total() == 1 && LocationResolver.GPS.equals(rec.fixes.get(0).provider), "GPS must win with single callback");
        }

        // 5. No internet (network silent), GPS responds -> GPS succeeds.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gpsGen = c.activeGenerations.get(LocationResolver.GPS);
            s.advanceMs(2000);
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.20, -45.89, 10.0f, 10));
            check(rec.fixes.size() == 1 && LocationResolver.GPS.equals(rec.fixes.get(0).provider), "GPS succeeds without network");
        }

        // 6. Approximate by limited permission (coarse only).
        {
            var c = new FakeClient();
            c.fine = false;
            c.coarse = true;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            check(!c.requestedProviders.contains(LocationResolver.GPS), "Must not request GPS without fine permission");
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 40.0f, 50));
            check(rec.fixes.size() == 1 && rec.fixes.get(0).approximate && rec.fixes.get(0).permissionApproximate, "Permission-approximate expected");
            check(rec.fixes.get(0).category == LocationResolver.Category.APPROXIMATE, "APPROXIMATE category expected");
        }

        // 7. Recent lastKnownLocation used on timeout; stale/invalid rejected.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            c.lastKnownGps = sample(s, LocationResolver.GPS, -23.19, -45.88, 25.0f, 60_000L);
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.fixes.size() == 1 && rec.fixes.get(0).lastKnown, "Recent lastKnown should be returned on timeout");
            check(rec.fixes.get(0).category == LocationResolver.Category.LAST_KNOWN, "LAST_KNOWN category expected");
        }
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            c.lastKnownGps = sample(s, LocationResolver.GPS, -23.19, -45.88, 15.0f, policy.lastKnownMaxAgeMs + 5_000L);
            c.lastKnownNetwork = sample(s, LocationResolver.NETWORK, Double.NaN, -45.88, 15.0f, 1000L);
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.TIMEOUT, "Stale/invalid lastKnown must be rejected -> TIMEOUT");
        }

        // 8. Location disabled -> DISABLED even if lastKnown exists.
        {
            var c = new FakeClient();
            c.locationEnabled = false;
            var s = new FakeScheduler();
            c.lastKnownGps = sample(s, LocationResolver.GPS, -23.19, -45.88, 10.0f, 1000L);
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.DISABLED, "DISABLED expected");
        }

        // 9. Permission denied vs blocked, and cancel during permission prompt.
        {
            var c = new FakeClient();
            c.fine = false;
            c.coarse = false;
            c.showRationale = true;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            check(c.permissionRequests == 1, "Permission prompt expected");
            r.onPermissionsReturned(c.lastPermissionRequestCode, true);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.DENIED, "DENIED expected");

            c.showRationale = false;
            var rec2 = new Recorder();
            r.requestCurrent(rec2);
            r.onPermissionsReturned(c.lastPermissionRequestCode, true);
            check(rec2.issues.size() == 1 && rec2.issues.get(0) == LocationResolver.Issue.BLOCKED, "BLOCKED expected");

            // Cancel while awaiting permission must clear busy state.
            var rec3 = new Recorder();
            r.requestCurrent(rec3);
            int cancelledCode = c.lastPermissionRequestCode;
            r.cancel();
            check(rec3.issues.size() == 1 && rec3.issues.get(0) == LocationResolver.Issue.UNAVAILABLE, "Cancel returns UNAVAILABLE");
            check(!r.isBusy(), "Resolver must not remain busy after cancel during permission");
            r.onPermissionsReturned(cancelledCode, true);
            check(rec3.total() == 1, "Late permission callback ignored");
        }

        // 10. Cancel during active request, late callback ignored, consecutive request succeeds.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec1 = new Recorder();
            r.requestCurrent(rec1);
            int oldGen = c.activeGenerations.get(LocationResolver.GPS);

            // Concurrent request rejected without disrupting first.
            var recBusy = new Recorder();
            r.requestCurrent(recBusy);
            check(recBusy.issues.size() == 1 && recBusy.issues.get(0) == LocationResolver.Issue.UNAVAILABLE, "Busy request rejected");

            r.cancel();
            check(rec1.issues.size() == 1 && rec1.issues.get(0) == LocationResolver.Issue.UNAVAILABLE, "Cancelled request fails once");
            r.onLocationSample(oldGen, sample(s, LocationResolver.GPS, -23.19, -45.88, 10.0f, 10));
            check(rec1.total() == 1, "Late location sample after cancel must be ignored");

            var rec2 = new Recorder();
            r.requestCurrent(rec2);
            int newGen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(newGen, sample(s, LocationResolver.GPS, -23.55, -46.63, 10.0f, 10));
            check(rec2.fixes.size() == 1, "Consecutive request after cancel must succeed");
        }

        // 11. Provider disabled mid-request: GPS disabled promotes buffered NETWORK candidate immediately.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(gen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 70.0f, 50));
            r.onProviderDisabled(gen, LocationResolver.GPS);
            check(rec.fixes.size() == 1 && LocationResolver.NETWORK.equals(rec.fixes.get(0).provider), "Buffered network fix promoted on GPS disable");
            checkAllClean(c, s);
        }

        // 12. REV78-01: lastKnown valid at start (115s) expires during totalTimeoutMs (15s) -> TIMEOUT.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            c.lastKnownGps = sample(s, LocationResolver.GPS, -23.19, -45.88, 20.0f, policy.lastKnownMaxAgeMs - 5_000L);
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.TIMEOUT, "Expired lastKnown at delivery must be rejected");
            checkAllClean(c, s);
        }

        // 13. REV78-01: live candidate received near liveMaxAgeMs (28s) expires during gpsGraceMs (4s).
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 80.0f, policy.liveMaxAgeMs - 2_000L));
            s.advanceMs(policy.gpsGraceMs);
            check(rec.total() == 0, "Expired buffered candidate must be discarded instead of delivered");
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.TIMEOUT, "Should time out if no fresh sample arrives");
            checkAllClean(c, s);
        }

        // 14. REV78-02: excessively low accuracy (> maxAcceptableLowAccuracyMeters) rejected.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, policy.maxAcceptableLowAccuracyMeters + 500.0f, 100));
            s.advanceMs(policy.totalTimeoutMs);
            check(rec.issues.size() == 1 && rec.issues.get(0) == LocationResolver.Issue.TIMEOUT, "Excessively inaccurate sample must be rejected");
            checkAllClean(c, s);
        }

        // 15. REV78-03: GPS low accuracy (120m) buffered, then GPS precise (10m) wins immediately.
        {
            var c = new FakeClient();
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int gpsGen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.19, -45.88, 120.0f, 50));
            check(rec.total() == 0, "Low-accuracy GPS sample must wait briefly for refinement");
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.191, -45.881, 10.0f, 20));
            check(rec.fixes.size() == 1 && rec.fixes.get(0).accuracyMeters == 10.0f, "Refined GPS sample should win immediately");
            checkAllClean(c, s);
        }

        // 16. Provider registration failure: one fails -> other succeeds; both fail -> UNAVAILABLE.
        {
            var c = new FakeClient();
            c.gpsRequestResult = false;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 30.0f, 50));
            check(rec.fixes.size() == 1 && LocationResolver.NETWORK.equals(rec.fixes.get(0).provider), "Network succeeds when GPS registration fails");
            checkAllClean(c, s);

            c.networkRequestResult = false;
            var rec2 = new Recorder();
            r.requestCurrent(rec2);
            check(rec2.issues.size() == 1 && rec2.issues.get(0) == LocationResolver.Issue.UNAVAILABLE, "Both registrations failing returns UNAVAILABLE");
            checkAllClean(c, s);
        }

        // 17. REV78-04: late permission callback from cancelled request ignored during new request.
        {
            var c = new FakeClient();
            c.fine = false;
            c.coarse = false;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec1 = new Recorder();
            r.requestCurrent(rec1);
            int oldCode = c.lastPermissionRequestCode;
            r.cancel();
            c.fine = true;
            c.coarse = true;
            var rec2 = new Recorder();
            r.requestCurrent(rec2);
            // Late permission callback arrives while rec2 is already locating (not awaitingPermission).
            r.onPermissionsReturned(oldCode, false);
            check(rec2.total() == 0, "Late permission callback must not disrupt new request");
            int gpsGen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.19, -45.88, 12.0f, 10));
            check(rec2.fixes.size() == 1, "New request completes normally");
            checkAllClean(c, s);
        }

        // 18. REV78-05: coarse permission + low accuracy preserves both flags.
        {
            var c = new FakeClient();
            c.fine = false;
            c.coarse = true;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec = new Recorder();
            r.requestCurrent(rec);
            int netGen = c.activeGenerations.get(LocationResolver.NETWORK);
            r.onLocationSample(netGen, sample(s, LocationResolver.NETWORK, -23.19, -45.88, 120.0f, 50));
            check(rec.fixes.size() == 1, "Fix expected");
            var fix = rec.fixes.get(0);
            check(fix.permissionApproximate && fix.lowAccuracy && fix.approximate, "Both permissionApproximate and lowAccuracy must be true");
            check(fix.category == LocationResolver.Category.LOW_ACCURACY, "LOW_ACCURACY category expected");
            checkAllClean(c, s);
        }

        // 19. REV78-04: cancelled permission request followed by new request ALSO awaiting permission.
        {
            var c = new FakeClient();
            c.fine = false;
            c.coarse = false;
            var s = new FakeScheduler();
            var r = new LocationResolver(policy, c, s);
            var rec1 = new Recorder();
            r.requestCurrent(rec1);
            int code1 = c.lastPermissionRequestCode;
            r.cancel();

            var rec2 = new Recorder();
            r.requestCurrent(rec2);
            int code2 = c.lastPermissionRequestCode;
            check(code1 != code2, "Each permission request must use a distinct requestCode");

            // Late denial from cancelled request 1 arrives while request 2 is awaiting permission.
            r.onPermissionsReturned(code1, false);
            check(rec2.total() == 0 && r.isBusy(), "Late callback from cancelled request must not affect active permission wait");

            c.fine = true;
            c.coarse = true;
            r.onPermissionsReturned(code2, true);
            int gpsGen = c.activeGenerations.get(LocationResolver.GPS);
            r.onLocationSample(gpsGen, sample(s, LocationResolver.GPS, -23.19, -45.88, 12.0f, 10));
            check(rec2.fixes.size() == 1, "Active request must succeed after its own permission callback");
            checkAllClean(c, s);
        }

        System.out.println("LocationResolverTest passed");
    }

    private static void checkAllClean(FakeClient c, FakeScheduler s) {
        check(c.activeGenerations.isEmpty(), "Active listeners must be empty after terminal state");
        for (ScheduledTask t : s.tasks) {
            check(t.cancelled, "All scheduled timers must be cancelled/completed after terminal state");
        }
    }
}
