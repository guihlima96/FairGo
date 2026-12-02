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
import io.flutter.plugin.common.MethodChannel;
import java.util.HashMap;

/** One foreground fix. All callbacks and cleanup run on the main looper. */
final class ForegroundLocation {
    static final int PERMISSION_REQUEST = 4921;
    private static final String FINE = Manifest.permission.ACCESS_FINE_LOCATION;
    private static final String COARSE = Manifest.permission.ACCESS_COARSE_LOCATION;
    private final Activity activity;
    private final LocationManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MethodChannel.Result pending;
    private LocationListener listener;
    private boolean awaitingPermission;
    private final Runnable timeout = () -> finish("unavailable");

    ForegroundLocation(Activity activity) {
        this.activity = activity;
        manager = activity.getSystemService(LocationManager.class);
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    void current(MethodChannel.Result result) {
        if (pending != null || awaitingPermission) {
            result.success("unavailable");
            return;
        }
        pending = result;
        if (granted(COARSE) || granted(FINE)) {
            locate();
        } else {
            awaitingPermission = true;
            activity.requestPermissions(new String[]{COARSE, FINE}, PERMISSION_REQUEST);
        }
    }

    void permissionsReturned(boolean answered) {
        awaitingPermission = false;
        if (pending == null) return;
        if (granted(COARSE) || granted(FINE)) locate();
        else finish(answered && !activity.shouldShowRequestPermissionRationale(COARSE)
            ? "blocked" : "denied");
    }

    @SuppressWarnings("deprecation") // requestSingleUpdate supports the Android 10 baseline.
    private void locate() {
        try {
            if (!manager.isLocationEnabled()) { finish("disabled"); return; }
            boolean fine = granted(FINE);
            String provider;
            if (fine && manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
                provider = LocationManager.GPS_PROVIDER;
            else if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                provider = LocationManager.NETWORK_PROVIDER;
            else { finish("unavailable"); return; }

            listener = new LocationListener() {
                public void onLocationChanged(Location location) {
                    if (listener != this) return;
                    var fix = new HashMap<String,Object>();
                    fix.put("latitude", location.getLatitude());
                    fix.put("longitude", location.getLongitude());
                    fix.put("approximate", !granted(FINE));
                    finish(fix);
                }
                public void onProviderDisabled(String name) {
                    if (listener == this) finish(manager.isLocationEnabled() ? "unavailable" : "disabled");
                }
                public void onProviderEnabled(String name) {}
                public void onStatusChanged(String name, int status, Bundle extras) {}
            };
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
            handler.postDelayed(timeout, 20000);
        } catch (SecurityException | IllegalArgumentException ex) {
            finish("unavailable");
        }
    }

    void cancel() { finish("unavailable"); }

    private void finish(Object value) {
        handler.removeCallbacks(timeout);
        if (listener != null) {
            try { manager.removeUpdates(listener); } catch (SecurityException ignored) {}
            listener = null;
        }
        var reply = pending;
        pending = null;
        if (reply != null) reply.success(value);
    }
}
