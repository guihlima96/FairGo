package br.fairgo.driver;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.location.Location;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.flutter.plugin.common.MethodChannel;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** API 29 instrumentation smoke test for ForegroundLocation Android adapter. */
public final class LocationInstrumentation extends Instrumentation {
    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        Activity activity = null;
        try {
            // 1. Verify android.location.Location -> LocationResolver.Sample mapping.
            Location androidLoc = new Location("gps");
            androidLoc.setLatitude(-23.19);
            androidLoc.setLongitude(-45.886);
            androidLoc.setAccuracy(14.5f);
            long nowNanos = SystemClock.elapsedRealtimeNanos();
            androidLoc.setElapsedRealtimeNanos(nowNanos);
            androidLoc.setTime(System.currentTimeMillis());
            LocationResolver.Sample sample = ForegroundLocation.toSample("gps", androidLoc);
            if (sample == null || !sample.hasAccuracy || sample.accuracyMeters != 14.5f
                    || sample.elapsedRealtimeNanos != nowNanos) {
                throw new AssertionError("Sample conversion failed");
            }
            if (ForegroundLocation.toSample("gps", null) != null) {
                throw new AssertionError("Null location must return null sample");
            }

            // 2. Exercise ForegroundLocation lifecycle on MainActivity in API 29.
            Intent intent = new Intent(getTargetContext(), MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = startActivitySync(intent);
            final Activity host = activity;

            CountDownLatch latch = new CountDownLatch(1);
            AtomicInteger replies = new AtomicInteger();
            AtomicReference<Object> value = new AtomicReference<>();
            AtomicReference<Throwable> error = new AtomicReference<>();

            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    ForegroundLocation loc = new ForegroundLocation(host);
                    loc.permissionsReturned(false);
                    loc.cancel();
                    loc.current(new MethodChannel.Result() {
                        @Override public void success(Object res) {
                            replies.incrementAndGet();
                            value.set(res);
                        }
                        @Override public void error(String code, String msg, Object details) {
                            replies.incrementAndGet();
                        }
                        @Override public void notImplemented() {
                            replies.incrementAndGet();
                        }
                    });
                    loc.cancel();
                    loc.permissionsReturned(true);
                } catch (Throwable t) {
                    error.set(t);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("MainLooper ForegroundLocation test timed out");
            }
            if (error.get() != null) {
                throw new AssertionError("ForegroundLocation threw on main looper", error.get());
            }
            if (replies.get() != 1 || !"unavailable".equals(value.get())) {
                throw new AssertionError("Expected single 'unavailable' reply, got count="
                        + replies.get() + " value=" + value.get());
            }

            result.putString("location", "passed");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            result.putString("location", "failed: " + t.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (activity != null) {
                final Activity toFinish = activity;
                new Handler(Looper.getMainLooper()).post(toFinish::finish);
            }
        }
    }
}
