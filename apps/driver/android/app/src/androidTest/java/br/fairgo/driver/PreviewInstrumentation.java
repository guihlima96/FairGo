package br.fairgo.driver;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.FlutterException;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.StandardMethodCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class PreviewInstrumentation extends Instrumentation {
    private enum BindMode { NORMAL, STALL, BIND_FALSE_ONCE, THROW_ON_UNBIND_ONCE }

    private static final class TrackingAppContext extends ContextWrapper {
        final Set<ServiceConnection> realBound = Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<ServiceConnection> stalledBound = Collections.newSetFromMap(new IdentityHashMap<>());
        final AtomicInteger binds = new AtomicInteger();
        final AtomicInteger unbinds = new AtomicInteger();
        final AtomicInteger mismatchedUnbinds = new AtomicInteger();
        volatile BindMode mode = BindMode.NORMAL;
        volatile boolean allowFalseCleanup;
        volatile ServiceConnection lastStalled;
        volatile CountDownLatch bindLatch;

        TrackingAppContext(Context app) {
            super(app);
        }

        @Override public Context getApplicationContext() {
            return this;
        }

        @Override public boolean bindService(Intent service, ServiceConnection conn, int flags) {
            binds.incrementAndGet();
            if (mode == BindMode.BIND_FALSE_ONCE) {
                mode = BindMode.NORMAL;
                allowFalseCleanup = true;
                return false;
            }
            allowFalseCleanup = false;
            if (mode == BindMode.STALL) {
                stalledBound.add(conn);
                lastStalled = conn;
                CountDownLatch latch = bindLatch;
                if (latch != null) latch.countDown();
                return true;
            }
            boolean ok = super.bindService(service, conn, flags);
            if (ok) realBound.add(conn);
            return ok;
        }

        @Override public void unbindService(ServiceConnection conn) {
            unbinds.incrementAndGet();
            if (stalledBound.remove(conn)) {
                return;
            }
            if (!realBound.remove(conn)) {
                if (allowFalseCleanup) {
                    allowFalseCleanup = false;
                    return;
                }
                mismatchedUnbinds.incrementAndGet();
                throw new IllegalArgumentException("Service not registered");
            }
            boolean fail = mode == BindMode.THROW_ON_UNBIND_ONCE;
            if (fail) mode = BindMode.NORMAL;
            super.unbindService(conn);
            if (fail) throw new IllegalArgumentException("simulated-unbind-failure");
        }

        int activeCount() {
            return realBound.size() + stalledBound.size();
        }
    }

    private static final class ActivityLikeContext extends ContextWrapper {
        private final Context app;
        final AtomicInteger directBindOrUnbind = new AtomicInteger();

        ActivityLikeContext(Context base, Context app) {
            super(base);
            this.app = app;
        }

        @Override public Context getApplicationContext() {
            return app;
        }

        @Override public boolean bindService(Intent service, ServiceConnection conn, int flags) {
            directBindOrUnbind.incrementAndGet();
            throw new AssertionError("activity-context-bind");
        }

        @Override public void unbindService(ServiceConnection conn) {
            directBindOrUnbind.incrementAndGet();
            throw new AssertionError("activity-context-unbind");
        }
    }

    private static final class CallOutcome {
        final AtomicInteger replyCount = new AtomicInteger();
        final ArrayBlockingQueue<Object> box = new ArrayBlockingQueue<>(2);
        private static final Object NULL_SENTINEL = new Object();
        private static final Object NOT_IMPLEMENTED = new Object();

        Object awaitResult(int seconds) throws InterruptedException {
            Object item = box.poll(seconds, TimeUnit.SECONDS);
            if (item == null) throw new AssertionError("reply-timeout");
            if (item instanceof RuntimeException failure) throw failure;
            return item == NULL_SENTINEL ? null : item;
        }
    }

    private static final class TestMessenger implements BinaryMessenger {
        private final Handler main = new Handler(Looper.getMainLooper());
        private volatile BinaryMessageHandler handler;

        @Override public void send(String channel, ByteBuffer message) {
            send(channel, message, null);
        }

        @Override public void send(String channel, ByteBuffer message, BinaryReply callback) {
            main.post(() -> {
                BinaryMessageHandler target = handler;
                if (target == null) {
                    if (callback != null) callback.reply(null);
                    return;
                }
                target.onMessage(message, callback);
            });
        }

        @Override public void setMessageHandler(String channel, BinaryMessageHandler handler) {
            if ("br.fairgo.driver/preview".equals(channel)) {
                this.handler = handler;
            }
        }

        CallOutcome invoke(String method, Object arguments) {
            ByteBuffer encoded = StandardMethodCodec.INSTANCE.encodeMethodCall(new MethodCall(method, arguments));
            encoded.position(0);
            CallOutcome outcome = new CallOutcome();
            send("br.fairgo.driver/preview", encoded, reply -> {
                int count = outcome.replyCount.incrementAndGet();
                if (count > 1) {
                    outcome.box.offer(new AssertionError("duplicate-reply"));
                    return;
                }
                if (reply == null) {
                    outcome.box.offer(CallOutcome.NOT_IMPLEMENTED);
                    return;
                }
                reply.position(0);
                try {
                    Object decoded = StandardMethodCodec.INSTANCE.decodeEnvelope(reply);
                    outcome.box.offer(decoded == null ? CallOutcome.NULL_SENTINEL : decoded);
                } catch (RuntimeException failure) {
                    outcome.box.offer(failure);
                }
            });
            return outcome;
        }
    }

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle outcome = new Bundle();
        int status = Activity.RESULT_CANCELED;
        try {
            verifyPreviewLifecycle();
            outcome.putString("preview", "passed");
            status = Activity.RESULT_OK;
        } catch (Throwable failure) {
            String detail = failure.getMessage();
            outcome.putString("preview", failure.getClass().getSimpleName() + (detail != null ? ":" + detail : ""));
        } finally {
            finish(status, outcome);
        }
    }

    private void flushMain() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(latch::countDown);
        if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("main-flush");
    }

    private static Map<String, Object> renderArgs(int id, byte[] bytes, int page) {
        var args = new HashMap<String, Object>();
        args.put("id", id);
        args.put("bytes", bytes);
        args.put("page", page);
        return args;
    }

    private static Map<String, Object> cancelArgs(int id) {
        var args = new HashMap<String, Object>();
        args.put("id", id);
        return args;
    }

    private static void expectPreviewError(CallOutcome call) throws InterruptedException {
        try {
            call.awaitResult(15);
            throw new AssertionError("expected-preview-error");
        } catch (FlutterException expected) {
            if (!"preview".equals(expected.code)) throw new AssertionError("error-code");
        }
        if (call.replyCount.get() != 1) throw new AssertionError("error-reply-count");
    }

    private void verifyPreviewLifecycle() throws Exception {
        if (PreviewChannel.TIMEOUT_MS != 12_000) throw new AssertionError("default-timeout");
        if (DocumentReader.MAX_BYTES != 4 * 1024 * 1024) throw new AssertionError("max-bytes");
        if (PreviewChannel.availablePermits() != 1) throw new AssertionError("initial-permits");

        Context target = getTargetContext();
        Context baseApp = target.getApplicationContext();
        var trackingApp = new TrackingAppContext(baseApp != null ? baseApp : target);
        var activityContext = new ActivityLikeContext(target, trackingApp);
        var messenger = new TestMessenger();

        final PreviewChannel[] holder = new PreviewChannel[1];
        runOnMainSync(() -> holder[0] = new PreviewChannel(activityContext, messenger));
        PreviewChannel channel = holder[0];

        try {
            var jpegStream = new ByteArrayOutputStream();
            Bitmap source = Bitmap.createBitmap(2500, 300, Bitmap.Config.ARGB_8888);
            try {
                source.eraseColor(Color.BLUE);
                source.compress(Bitmap.CompressFormat.JPEG, 90, jpegStream);
            } finally {
                source.recycle();
            }
            byte[] jpeg = jpegStream.toByteArray();
            byte[] singlePdf = pdf(1);
            byte[] multiPdf = pdf(2);

            // 1. Real PreviewChannel connect -> render -> disconnect for JPEG and consecutive PDF renders.
            checkChannelRender(messenger, 1, jpeg, 0, 1, Color.BLUE);
            checkInvariants(activityContext, trackingApp, 1, 1);

            checkChannelRender(messenger, 2, singlePdf, 0, 1, Color.RED);
            checkInvariants(activityContext, trackingApp, 2, 2);

            checkChannelRender(messenger, 3, multiPdf, 1, 2, Color.BLUE);
            checkInvariants(activityContext, trackingApp, 3, 3);

            checkChannelRender(messenger, 4, multiPdf, 0, 2, Color.RED);
            checkInvariants(activityContext, trackingApp, 4, 4);

            // 2. Invalid PDF and boundary validation through real PreviewChannel.
            expectPreviewError(messenger.invoke("render", renderArgs(5, new byte[]{37, 80, 68, 70, 45}, 0)));
            flushMain();
            checkInvariants(activityContext, trackingApp, 5, 5);

            expectPreviewError(messenger.invoke("render", renderArgs(6, new byte[DocumentReader.MAX_BYTES + 1], 0)));
            expectPreviewError(messenger.invoke("render", renderArgs(7, singlePdf, -1)));
            expectPreviewError(messenger.invoke("render", renderArgs(8, new byte[]{1, 2}, 0)));
            Object unknown = messenger.invoke("unknown", null).awaitResult(5);
            if (unknown != CallOutcome.NOT_IMPLEMENTED) throw new AssertionError("not-implemented");
            checkInvariants(activityContext, trackingApp, 5, 5);

            // 3. Cancellation, idempotent duplicate cancel, render limit while active, late callback, and substitution.
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome cancelledRender = messenger.invoke("render", renderArgs(10, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("stall-bind");
            if (PreviewChannel.availablePermits() != 0) throw new AssertionError("permit-held");

            // Concurrent render while active must be rejected without leaking permits.
            expectPreviewError(messenger.invoke("render", renderArgs(11, singlePdf, 0)));

            ServiceConnection cancelledConn = trackingApp.lastStalled;
            CallOutcome cancel1 = messenger.invoke("cancel", cancelArgs(10));
            CallOutcome cancel2 = messenger.invoke("cancel", cancelArgs(10));
            if (cancel1.awaitResult(5) != null || cancel1.replyCount.get() != 1) throw new AssertionError("cancel-1");
            if (cancel2.awaitResult(5) != null || cancel2.replyCount.get() != 1) throw new AssertionError("cancel-2");
            expectPreviewError(cancelledRender);
            checkInvariants(activityContext, trackingApp, 6, 6);

            // Immediate substitution with real PreviewService + late callbacks on the cancelled connection.
            trackingApp.mode = BindMode.NORMAL;
            runOnMainSync(() -> {
                cancelledConn.onServiceConnected(new ComponentName(trackingApp, PreviewService.class), new Binder());
                cancelledConn.onServiceDisconnected(new ComponentName(trackingApp, PreviewService.class));
            });
            checkChannelRender(messenger, 12, multiPdf, 1, 2, Color.BLUE);
            if (cancelledRender.replyCount.get() != 1) throw new AssertionError("cancelled-single-reply");
            checkInvariants(activityContext, trackingApp, 7, 7);

            // 4. Unexpected disconnection / binding death / null binding idempotency.
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome disconnectedRender = messenger.invoke("render", renderArgs(20, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("disconnect-bind");
            ServiceConnection droppedConn = trackingApp.lastStalled;
            runOnMainSync(() -> {
                ComponentName cn = new ComponentName(trackingApp, PreviewService.class);
                droppedConn.onServiceDisconnected(cn);
                droppedConn.onBindingDied(cn);
                droppedConn.onNullBinding(cn);
            });
            expectPreviewError(disconnectedRender);
            checkInvariants(activityContext, trackingApp, 8, 8);

            // 5. bindService returning false and unbindService throwing IllegalArgumentException without killing main.
            trackingApp.mode = BindMode.BIND_FALSE_ONCE;
            expectPreviewError(messenger.invoke("render", renderArgs(21, singlePdf, 0)));
            flushMain();
            if (PreviewChannel.availablePermits() != 1) throw new AssertionError("bind-false-permit");

            trackingApp.mode = BindMode.THROW_ON_UNBIND_ONCE;
            checkChannelRender(messenger, 22, singlePdf, 0, 1, Color.RED);
            flushMain();
            if (PreviewChannel.availablePermits() != 1 || trackingApp.activeCount() != 0) {
                throw new AssertionError("unbind-exception-recovery");
            }
        } finally {
            runOnMainSync(channel::dispose);
        }

        // 6. Timeout and late callbacks, followed by consecutive render and active dispose().
        var timeoutMessenger = new TestMessenger();
        final PreviewChannel[] shortHolder = new PreviewChannel[1];
        runOnMainSync(() -> shortHolder[0] = new PreviewChannel(activityContext, timeoutMessenger, null, 80));
        PreviewChannel shortChannel = shortHolder[0];
        try {
            byte[] singlePdf = pdf(1);
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome timedOut = timeoutMessenger.invoke("render", renderArgs(30, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout-bind");
            ServiceConnection timedOutConn = trackingApp.lastStalled;
            expectPreviewError(timedOut);
            runOnMainSync(() -> {
                ComponentName cn = new ComponentName(trackingApp, PreviewService.class);
                timedOutConn.onServiceConnected(cn, new Binder());
                timedOutConn.onServiceDisconnected(cn);
            });
            flushMain();
            if (timedOut.replyCount.get() != 1 || PreviewChannel.availablePermits() != 1 || trackingApp.activeCount() != 0) {
                throw new AssertionError("timeout-invariants");
            }

            // Consecutive real render after timeout recovery (with generous timeout channel).
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome disposedRender = timeoutMessenger.invoke("render", renderArgs(31, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("dispose-bind");
            runOnMainSync(() -> {
                shortChannel.dispose();
                shortChannel.dispose();
            });
            expectPreviewError(disposedRender);
            if (PreviewChannel.availablePermits() != 1 || trackingApp.activeCount() != 0) {
                throw new AssertionError("dispose-invariants");
            }
        } finally {
            runOnMainSync(shortChannel::dispose);
        }

        // 7. Final consecutive render on fresh PreviewChannel + temporary file check.
        var finalMessenger = new TestMessenger();
        final PreviewChannel[] finalHolder = new PreviewChannel[1];
        trackingApp.mode = BindMode.NORMAL;
        runOnMainSync(() -> finalHolder[0] = new PreviewChannel(activityContext, finalMessenger));
        try {
            checkChannelRender(finalMessenger, 40, pdf(1), 0, 1, Color.RED);
        } finally {
            runOnMainSync(finalHolder[0]::dispose);
        }

        if (activityContext.directBindOrUnbind.get() != 0) throw new AssertionError("activity-context-misuse");
        if (trackingApp.mismatchedUnbinds.get() != 0) throw new AssertionError("mismatched-unbinds");
        if (trackingApp.activeCount() != 0) throw new AssertionError("leaked-connections");
        if (PreviewChannel.availablePermits() != 1) throw new AssertionError("final-permits");
        String[] leftovers = trackingApp.getCacheDir().list((dir, name) -> name.startsWith("preview-"));
        if (leftovers == null || leftovers.length != 0) throw new AssertionError("temporary-file");
    }

    private void checkInvariants(ActivityLikeContext activityContext, TrackingAppContext trackingApp,
                                 int expectedBinds, int expectedUnbinds) throws InterruptedException {
        flushMain();
        if (activityContext.directBindOrUnbind.get() != 0) throw new AssertionError("activity-misuse");
        if (trackingApp.mismatchedUnbinds.get() != 0) throw new AssertionError("mismatched-unbind");
        if (trackingApp.activeCount() != 0) throw new AssertionError("active-connection");
        if (trackingApp.binds.get() != expectedBinds) throw new AssertionError("bind-count:" + trackingApp.binds.get());
        if (trackingApp.unbinds.get() != expectedUnbinds) throw new AssertionError("unbind-count:" + trackingApp.unbinds.get());
        if (PreviewChannel.availablePermits() != 1) throw new AssertionError("permits:" + PreviewChannel.availablePermits());
    }

    @SuppressWarnings("unchecked")
    private static void checkChannelRender(TestMessenger messenger, int id, byte[] bytes, int page, int count, int expected)
            throws Exception {
        CallOutcome call = messenger.invoke("render", renderArgs(id, bytes, page));
        Map<String, Object> result = (Map<String, Object>) call.awaitResult(15);
        if (call.replyCount.get() != 1) throw new AssertionError("render-reply-count");
        if (result == null || !Integer.valueOf(count).equals(result.get("pages"))) throw new AssertionError("count");
        byte[] encoded = (byte[]) result.get("image");
        Bitmap decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.length);
        try {
            if (Math.max(decoded.getWidth(), decoded.getHeight()) > 1200) throw new AssertionError("dimensions");
            int actual = decoded.getPixel(decoded.getWidth() / 2, decoded.getHeight() / 2);
            if (Math.abs(Color.red(actual) - Color.red(expected)) > 4 ||
                    Math.abs(Color.blue(actual) - Color.blue(expected)) > 4) {
                throw new AssertionError("page-content");
            }
        } finally {
            decoded.recycle();
        }
    }

    private static byte[] pdf(int pages) throws IOException {
        var doc = new PdfDocument();
        try {
            for (int i = 0; i < pages; i++) {
                var page = doc.startPage(new PdfDocument.PageInfo.Builder(200, 300, i + 1).create());
                page.getCanvas().drawColor(i == 0 ? Color.RED : Color.BLUE);
                doc.finishPage(page);
            }
            var bytes = new ByteArrayOutputStream();
            doc.writeTo(bytes);
            return bytes.toByteArray();
        } finally {
            doc.close();
        }
    }
}
