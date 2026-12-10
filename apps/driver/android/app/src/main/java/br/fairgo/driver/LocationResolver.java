package br.fairgo.driver;

import java.util.Objects;

/**
 * Pure-Java coordinator for foreground location acquisition.
 * Coordinates GPS and network providers, monotonic freshness checks at selection
 * and delivery, bounded accuracy limits, single-flight lifecycle, and permission safety.
 */
final class LocationResolver {
    enum Issue { DENIED, BLOCKED, DISABLED, TIMEOUT, UNAVAILABLE }

    enum Category { PRECISE, APPROXIMATE, LOW_ACCURACY, LAST_KNOWN }

    static final class Policy {
        final long totalTimeoutMs;
        final long gpsGraceMs;
        final long lastKnownMaxAgeMs;
        final long liveMaxAgeMs;
        final float preciseAccuracyMeters;
        final float maxLiveAccuracyMeters;
        final float maxLastKnownAccuracyMeters;
        final float maxAcceptableLowAccuracyMeters;

        Policy(
                long totalTimeoutMs,
                long gpsGraceMs,
                long lastKnownMaxAgeMs,
                long liveMaxAgeMs,
                float preciseAccuracyMeters,
                float maxLiveAccuracyMeters,
                float maxLastKnownAccuracyMeters,
                float maxAcceptableLowAccuracyMeters) {
            this.totalTimeoutMs = totalTimeoutMs;
            this.gpsGraceMs = gpsGraceMs;
            this.lastKnownMaxAgeMs = lastKnownMaxAgeMs;
            this.liveMaxAgeMs = liveMaxAgeMs;
            this.preciseAccuracyMeters = preciseAccuracyMeters;
            this.maxLiveAccuracyMeters = maxLiveAccuracyMeters;
            this.maxLastKnownAccuracyMeters = maxLastKnownAccuracyMeters;
            this.maxAcceptableLowAccuracyMeters = maxAcceptableLowAccuracyMeters;
        }

        static Policy defaults() {
            return new Policy(
                    15_000L,
                    4_000L,
                    120_000L,
                    30_000L,
                    50.0f,
                    500.0f,
                    300.0f,
                    1_500.0f);
        }
    }

    static final class Sample {
        final String provider;
        final double latitude;
        final double longitude;
        final boolean hasAccuracy;
        final float accuracyMeters;
        final long elapsedRealtimeNanos;
        final long timeMs;

        Sample(
                String provider,
                double latitude,
                double longitude,
                boolean hasAccuracy,
                float accuracyMeters,
                long elapsedRealtimeNanos,
                long timeMs) {
            this.provider = provider;
            this.latitude = latitude;
            this.longitude = longitude;
            this.hasAccuracy = hasAccuracy;
            this.accuracyMeters = accuracyMeters;
            this.elapsedRealtimeNanos = elapsedRealtimeNanos;
            this.timeMs = timeMs;
        }
    }

    static final class Fix {
        final double latitude;
        final double longitude;
        final boolean approximate;
        final boolean permissionApproximate;
        final boolean lowAccuracy;
        final boolean lastKnown;
        final float accuracyMeters;
        final String provider;
        final Category category;
        final long ageMs;
        final long durationMs;

        Fix(
                double latitude,
                double longitude,
                boolean approximate,
                boolean permissionApproximate,
                boolean lowAccuracy,
                boolean lastKnown,
                float accuracyMeters,
                String provider,
                Category category,
                long ageMs,
                long durationMs) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.approximate = approximate;
            this.permissionApproximate = permissionApproximate;
            this.lowAccuracy = lowAccuracy;
            this.lastKnown = lastKnown;
            this.accuracyMeters = accuracyMeters;
            this.provider = provider;
            this.category = category;
            this.ageMs = ageMs;
            this.durationMs = durationMs;
        }
    }

    interface ProviderClient {
        boolean hasFinePermission();
        boolean hasCoarsePermission();
        boolean isLocationEnabled();
        boolean isProviderEnabled(String provider);
        Sample getLastKnown(String provider);
        boolean requestUpdates(String provider, int generation);
        void removeUpdates(String provider);
        void requestPermissions(int requestCode);
        boolean shouldShowRationale();
    }

    interface Scheduler {
        long elapsedRealtimeNanos();
        long currentTimeMs();
        Runnable schedule(long delayMs, Runnable task);
        void log(String event);
    }

    interface Callback {
        void onFix(Fix fix);
        void onFailure(Issue issue);
    }

    static final int PERMISSION_REQUEST_BASE = 4921;
    static final int PERMISSION_REQUEST_RANGE = 50;
    static final String GPS = "gps";
    static final String NETWORK = "network";

    private final Policy policy;
    private final ProviderClient client;
    private final Scheduler scheduler;

    private Callback pending;
    private boolean awaitingPermission;
    private int generation;
    private int permissionGeneration;
    private int permissionSequence;
    private int activePermissionRequestCode;
    private long requestStartNanos;
    private boolean fineAtStart;
    private boolean gpsActive;
    private boolean networkActive;
    private Sample bestLiveCandidate;
    private Sample bestLowAccuracyCandidate;
    private Sample bestLastKnownCandidate;
    private Runnable totalTimer;
    private Runnable graceTimer;

    LocationResolver(Policy policy, ProviderClient client, Scheduler scheduler) {
        this.policy = Objects.requireNonNull(policy);
        this.client = Objects.requireNonNull(client);
        this.scheduler = Objects.requireNonNull(scheduler);
    }

    void requestCurrent(Callback callback) {
        Objects.requireNonNull(callback);
        if (pending != null || awaitingPermission) {
            scheduler.log("location.rejected_busy");
            callback.onFailure(Issue.UNAVAILABLE);
            return;
        }
        pending = callback;
        requestStartNanos = scheduler.elapsedRealtimeNanos();
        generation++;
        scheduler.log("location.start fine=" + client.hasFinePermission()
                + " coarse=" + client.hasCoarsePermission());
        if (client.hasCoarsePermission() || client.hasFinePermission()) {
            startLocate(generation);
        } else {
            awaitingPermission = true;
            permissionGeneration = generation;
            activePermissionRequestCode =
                    PERMISSION_REQUEST_BASE + (permissionSequence++ % PERMISSION_REQUEST_RANGE);
            client.requestPermissions(activePermissionRequestCode);
        }
    }

    void onPermissionsReturned(int requestCode, boolean answered) {
        if (!awaitingPermission
                || pending == null
                || permissionGeneration != generation
                || requestCode != activePermissionRequestCode) {
            return;
        }
        awaitingPermission = false;
        permissionGeneration = 0;
        activePermissionRequestCode = 0;
        if (client.hasCoarsePermission() || client.hasFinePermission()) {
            startLocate(generation);
        } else {
            Issue issue = (answered && !client.shouldShowRationale()) ? Issue.BLOCKED : Issue.DENIED;
            finishFailure(issue, "permission_" + issue.name().toLowerCase());
        }
    }

    void onLocationSample(int gen, Sample sample) {
        if (pending == null || gen != generation || sample == null) return;
        if (!isValidCoordinates(sample.latitude, sample.longitude)) return;
        long ageMs = computeAgeMs(sample);
        if (ageMs < 0 || ageMs > policy.liveMaxAgeMs) return;
        if (!sample.hasAccuracy || !Float.isFinite(sample.accuracyMeters)
                || sample.accuracyMeters <= 0f
                || sample.accuracyMeters > policy.maxAcceptableLowAccuracyMeters) {
            return;
        }

        if (sample.accuracyMeters <= policy.maxLiveAccuracyMeters) {
            bestLiveCandidate = selectBetterFresh(sample, ageMs, bestLiveCandidate, policy.liveMaxAgeMs);
            if (bestLiveCandidate == null) return;
            long bestAgeMs = computeAgeMs(bestLiveCandidate);
            if (bestLiveCandidate.accuracyMeters <= policy.preciseAccuracyMeters
                    || (!gpsActive && !fineAtStart)) {
                finishSample(bestLiveCandidate, bestAgeMs, false);
                return;
            }
            scheduleGraceTimer(gen);
        } else {
            bestLowAccuracyCandidate = selectBetterFresh(
                    sample, ageMs, bestLowAccuracyCandidate, policy.liveMaxAgeMs);
        }
    }

    void onProviderDisabled(int gen, String provider) {
        if (pending == null || gen != generation || provider == null) return;
        scheduler.log("location.provider_disabled provider=" + provider);
        if (!client.isLocationEnabled()) {
            finishFailure(Issue.DISABLED, "location_disabled");
            return;
        }
        if (GPS.equals(provider)) {
            gpsActive = false;
            client.removeUpdates(GPS);
            Sample freshLive = takeFreshCandidate(bestLiveCandidate, policy.liveMaxAgeMs);
            bestLiveCandidate = freshLive;
            if (freshLive != null) {
                finishSample(freshLive, computeAgeMs(freshLive), false);
                return;
            }
        } else if (NETWORK.equals(provider)) {
            networkActive = false;
            client.removeUpdates(NETWORK);
        }
        if (!gpsActive && !networkActive) {
            concludeFallback(Issue.UNAVAILABLE);
        }
    }

    void cancel() {
        awaitingPermission = false;
        permissionGeneration = 0;
        activePermissionRequestCode = 0;
        if (pending == null) return;
        finishFailure(Issue.UNAVAILABLE, "cancelled");
    }

    boolean isBusy() {
        return pending != null || awaitingPermission;
    }

    private void startLocate(int gen) {
        if (!client.isLocationEnabled()) {
            finishFailure(Issue.DISABLED, "location_disabled");
            return;
        }
        fineAtStart = client.hasFinePermission();
        boolean coarseAtStart = client.hasCoarsePermission();
        boolean gpsEnabled = fineAtStart && client.isProviderEnabled(GPS);
        boolean networkEnabled = (fineAtStart || coarseAtStart) && client.isProviderEnabled(NETWORK);
        scheduler.log("location.providers gps=" + gpsEnabled + " network=" + networkEnabled);

        collectLastKnown(fineAtStart, coarseAtStart);

        if (!gpsEnabled && !networkEnabled) {
            concludeLastKnownOrFail(Issue.UNAVAILABLE, "no_providers");
            return;
        }

        gpsActive = gpsEnabled && client.requestUpdates(GPS, gen);
        networkActive = networkEnabled && client.requestUpdates(NETWORK, gen);

        if (!gpsActive && !networkActive) {
            concludeLastKnownOrFail(Issue.UNAVAILABLE, "request_failed");
            return;
        }

        totalTimer = scheduler.schedule(policy.totalTimeoutMs, () -> {
            if (pending == null || gen != generation) return;
            concludeFallback(Issue.TIMEOUT);
        });
    }

    private void collectLastKnown(boolean fine, boolean coarse) {
        bestLastKnownCandidate = null;
        if (fine) {
            considerLastKnown(client.getLastKnown(GPS), policy.maxLastKnownAccuracyMeters);
        }
        if (fine || coarse) {
            considerLastKnown(client.getLastKnown(NETWORK),
                    fine ? policy.maxLastKnownAccuracyMeters : policy.maxLiveAccuracyMeters);
        }
    }

    private void considerLastKnown(Sample sample, float maxAccuracy) {
        if (sample == null || !isValidCoordinates(sample.latitude, sample.longitude)) return;
        if (!sample.hasAccuracy || !Float.isFinite(sample.accuracyMeters)
                || sample.accuracyMeters <= 0f || sample.accuracyMeters > maxAccuracy) {
            return;
        }
        long ageMs = computeAgeMs(sample);
        if (ageMs < 0 || ageMs > policy.lastKnownMaxAgeMs) return;
        bestLastKnownCandidate = selectBetterFresh(
                sample, ageMs, bestLastKnownCandidate, policy.lastKnownMaxAgeMs);
    }

    private void scheduleGraceTimer(int gen) {
        if (graceTimer != null) return;
        graceTimer = scheduler.schedule(policy.gpsGraceMs, () -> {
            graceTimer = null;
            if (pending == null || gen != generation) return;
            Sample freshLive = takeFreshCandidate(bestLiveCandidate, policy.liveMaxAgeMs);
            bestLiveCandidate = freshLive;
            if (freshLive != null) {
                finishSample(freshLive, computeAgeMs(freshLive), false);
            }
        });
    }

    private void concludeFallback(Issue fallbackIssue) {
        Sample freshLive = takeFreshCandidate(bestLiveCandidate, policy.liveMaxAgeMs);
        bestLiveCandidate = freshLive;
        if (freshLive != null) {
            finishSample(freshLive, computeAgeMs(freshLive), false);
            return;
        }
        Sample freshLow = takeFreshCandidate(bestLowAccuracyCandidate, policy.liveMaxAgeMs);
        bestLowAccuracyCandidate = freshLow;
        if (freshLow != null) {
            finishSample(freshLow, computeAgeMs(freshLow), false);
            return;
        }
        concludeLastKnownOrFail(
                fallbackIssue,
                fallbackIssue == Issue.TIMEOUT ? "timeout" : "unavailable");
    }

    private void concludeLastKnownOrFail(Issue issue, String reason) {
        Sample freshLastKnown = takeFreshCandidate(bestLastKnownCandidate, policy.lastKnownMaxAgeMs);
        bestLastKnownCandidate = freshLastKnown;
        if (freshLastKnown != null) {
            finishSample(freshLastKnown, computeAgeMs(freshLastKnown), true);
        } else {
            finishFailure(issue, reason);
        }
    }

    private void finishSample(Sample sample, long ageMs, boolean lastKnown) {
        long maxAllowedAge = lastKnown ? policy.lastKnownMaxAgeMs : policy.liveMaxAgeMs;
        if (ageMs < 0 || ageMs > maxAllowedAge) {
            finishFailure(Issue.TIMEOUT, "expired_before_delivery");
            return;
        }
        boolean permissionApprox = !fineAtStart;
        boolean lowAccuracy = sample.accuracyMeters > policy.preciseAccuracyMeters;
        boolean approximate = permissionApprox || lowAccuracy;
        Category category;
        if (lastKnown) {
            category = Category.LAST_KNOWN;
        } else if (permissionApprox && !lowAccuracy) {
            category = Category.APPROXIMATE;
        } else if (lowAccuracy) {
            category = Category.LOW_ACCURACY;
        } else {
            category = Category.PRECISE;
        }
        long durationMs = Math.max(0L, (scheduler.elapsedRealtimeNanos() - requestStartNanos) / 1_000_000L);
        Fix fix = new Fix(
                sample.latitude,
                sample.longitude,
                approximate,
                permissionApprox,
                lowAccuracy,
                lastKnown,
                sample.accuracyMeters,
                sample.provider,
                category,
                ageMs,
                durationMs);
        scheduler.log("location.result outcome=fix provider=" + sample.provider
                + " category=" + category.name().toLowerCase()
                + " accuracyMeters=" + Math.round(sample.accuracyMeters)
                + " ageMs=" + ageMs
                + " durationMs=" + durationMs);
        Callback reply = cleanupAndTakeCallback();
        if (reply != null) reply.onFix(fix);
    }

    private void finishFailure(Issue issue, String reason) {
        long durationMs = Math.max(0L, (scheduler.elapsedRealtimeNanos() - requestStartNanos) / 1_000_000L);
        scheduler.log("location.result outcome=" + reason + " durationMs=" + durationMs);
        Callback reply = cleanupAndTakeCallback();
        if (reply != null) reply.onFailure(issue);
    }

    private Callback cleanupAndTakeCallback() {
        generation++;
        permissionGeneration = 0;
        activePermissionRequestCode = 0;
        awaitingPermission = false;
        if (totalTimer != null) {
            totalTimer.run();
            totalTimer = null;
        }
        if (graceTimer != null) {
            graceTimer.run();
            graceTimer = null;
        }
        if (gpsActive) {
            gpsActive = false;
            client.removeUpdates(GPS);
        }
        if (networkActive) {
            networkActive = false;
            client.removeUpdates(NETWORK);
        }
        bestLiveCandidate = null;
        bestLowAccuracyCandidate = null;
        bestLastKnownCandidate = null;
        Callback reply = pending;
        pending = null;
        return reply;
    }

    private Sample takeFreshCandidate(Sample candidate, long maxAgeMs) {
        if (candidate == null) return null;
        long ageMs = computeAgeMs(candidate);
        return (ageMs >= 0 && ageMs <= maxAgeMs) ? candidate : null;
    }

    private Sample selectBetterFresh(Sample candidate, long candidateAgeMs, Sample current, long maxAgeMs) {
        Sample freshCurrent = takeFreshCandidate(current, maxAgeMs);
        if (freshCurrent == null) return candidate;
        long currentAgeMs = computeAgeMs(freshCurrent);
        if (candidate.accuracyMeters + 5.0f < freshCurrent.accuracyMeters) return candidate;
        if (freshCurrent.accuracyMeters + 5.0f < candidate.accuracyMeters) return freshCurrent;
        return candidateAgeMs < currentAgeMs ? candidate : freshCurrent;
    }

    private long computeAgeMs(Sample sample) {
        if (sample.elapsedRealtimeNanos > 0) {
            long nowNanos = scheduler.elapsedRealtimeNanos();
            if (nowNanos < sample.elapsedRealtimeNanos) {
                return -1L;
            }
            return (nowNanos - sample.elapsedRealtimeNanos) / 1_000_000L;
        }
        if (sample.timeMs > 0) {
            long nowMs = scheduler.currentTimeMs();
            if (nowMs < sample.timeMs) {
                return -1L;
            }
            return nowMs - sample.timeMs;
        }
        return -1L;
    }

    private static boolean isValidCoordinates(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon)
                && lat >= -90.0 && lat <= 90.0
                && lon >= -180.0 && lon <= 180.0;
    }
}
