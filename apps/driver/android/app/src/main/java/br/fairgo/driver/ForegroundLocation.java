package br.fairgo.driver;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import io.flutter.plugin.common.MethodChannel;
import java.util.HashMap;
import java.util.Map;

/**
 * Android adapter for foreground location acquisition.
 * Delegates provider coordination, quality filtering, and timeout policy to LocationResolver.
 */
final class ForegroundLocation {
    static final int PERMISSION_REQUEST = 4921;
    private static final String TAG = "FairGoLocation";
    private static final String FINE = Manifest.permission.ACCESS_FINE_LOCATION;
    private static final String COARSE = Manifest.permission.ACCESS_COARSE_LOCATION;

    private final Activity activity;
    private final LocationManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, LocationListener> activeListeners = new HashMap<>();
    private final LocationResolver resolver;

    ForegroundLocation(Activity activity) {
        this.activity = activity;
        this.manager = activity.getSystemService(LocationManager.class);
        this.resolver = new LocationResolver(
                LocationResolver.Policy.defaults(),
                new AndroidProviderClient(),
                new MainLooperScheduler());
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    void current(MethodChannel.Result result) {
        resolver.requestCurrent(new LocationResolver.Callback() {
            @Override
            public void onFix(LocationResolver.Fix fix) {
                var payload = new HashMap<String, Object>();
                payload.put("latitude", fix.latitude);
                payload.put("longitude", fix.longitude);
                payload.put("approximate", fix.approximate);
                payload.put("permissionApproximate", fix.permissionApproximate);
                payload.put("lowAccuracy", fix.lowAccuracy);
                payload.put("lastKnown", fix.lastKnown);
                payload.put("accuracyMeters", (double) fix.accuracyMeters);
                payload.put("provider", fix.provider);
                payload.put("category", fix.category.name().toLowerCase());
                payload.put("ageMs", fix.ageMs);
                payload.put("durationMs", fix.durationMs);
                result.success(payload);
            }

            @Override
            public void onFailure(LocationResolver.Issue issue) {
                result.success(issue.name().toLowerCase());
            }
        });
    }

    static boolean handlesPermissionRequest(int requestCode) {
        return requestCode >= LocationResolver.PERMISSION_REQUEST_BASE
                && requestCode < LocationResolver.PERMISSION_REQUEST_BASE + LocationResolver.PERMISSION_REQUEST_RANGE;
    }

    void permissionsReturned(int requestCode, boolean answered) {
        resolver.onPermissionsReturned(requestCode, answered);
    }

    void cancel() {
        resolver.cancel();
    }

    private final class AndroidProviderClient implements LocationResolver.ProviderClient {
        @Override
        public boolean hasFinePermission() {
            return granted(FINE);
        }

        @Override
        public boolean hasCoarsePermission() {
            return granted(COARSE);
        }

        @Override
        public boolean isLocationEnabled() {
            return manager != null && manager.isLocationEnabled();
        }

        @Override
        public boolean isProviderEnabled(String provider) {
            if (manager == null) return false;
            try {
                return manager.isProviderEnabled(provider);
            } catch (IllegalArgumentException | SecurityException ex) {
                return false;
            }
        }

        @Override
        public LocationResolver.Sample getLastKnown(String provider) {
            if (manager == null) return null;
            try {
                Location loc = manager.getLastKnownLocation(provider);
                return toSample(provider, loc);
            } catch (SecurityException | IllegalArgumentException ex) {
                return null;
            }
        }

        @Override
        public boolean requestUpdates(String provider, int generation) {
            if (manager == null) return false;
            removeUpdates(provider);
            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    if (activeListeners.get(provider) != this) return;
                    resolver.onLocationSample(generation, toSample(provider, location));
                }

                @Override
                public void onProviderDisabled(String name) {
                    if (activeListeners.get(provider) == this) {
                        resolver.onProviderDisabled(generation, provider);
                    }
                }

                @Override
                public void onProviderEnabled(String name) {}

                @Override
                public void onStatusChanged(String name, int status, Bundle extras) {}
            };
            try {
                activeListeners.put(provider, listener);
                manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper());
                return true;
            } catch (SecurityException | IllegalArgumentException ex) {
                activeListeners.remove(provider, listener);
                return false;
            }
        }

        @Override
        public void removeUpdates(String provider) {
            LocationListener listener = activeListeners.remove(provider);
            if (listener != null && manager != null) {
                try {
                    manager.removeUpdates(listener);
                } catch (SecurityException | IllegalArgumentException ignored) {
                }
            }
        }

        @Override
        public void requestPermissions(int requestCode) {
            activity.requestPermissions(new String[]{COARSE, FINE}, requestCode);
        }

        @Override
        public boolean shouldShowRationale() {
            return activity.shouldShowRequestPermissionRationale(COARSE)
                    || activity.shouldShowRequestPermissionRationale(FINE);
        }
    }

    private final class MainLooperScheduler implements LocationResolver.Scheduler {
        @Override
        public long elapsedRealtimeNanos() {
            return SystemClock.elapsedRealtimeNanos();
        }

        @Override
        public long currentTimeMs() {
            return System.currentTimeMillis();
        }

        @Override
        public Runnable schedule(long delayMs, Runnable task) {
            handler.postDelayed(task, delayMs);
            return () -> handler.removeCallbacks(task);
        }

        @Override
        public void log(String event) {
            Log.i(TAG, event);
        }
    }

    static LocationResolver.Sample toSample(String fallbackProvider, Location loc) {
        if (loc == null) return null;
        String provider = loc.getProvider() != null ? loc.getProvider() : fallbackProvider;
        return new LocationResolver.Sample(
                provider,
                loc.getLatitude(),
                loc.getLongitude(),
                loc.hasAccuracy(),
                loc.getAccuracy(),
                loc.getElapsedRealtimeNanos(),
                loc.getTime());
    }
}
