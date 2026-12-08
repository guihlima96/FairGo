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
import android.os.Debug;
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
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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

        private static int sizeBytes(int length) {
            if (length < 254) return 1;
            return length <= 65535 ? 3 : 5;
        }

        private static void putSize(ByteBuffer out, int length) {
            if (length < 254) {
                out.put((byte) length);
            } else if (length <= 65535) {
                out.put((byte) 254);
                out.putShort((short) length);
            } else {
                out.put((byte) 255);
                out.putInt(length);
            }
        }

        private static void putString(ByteBuffer out, String value) {
            byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
            out.put((byte) 7);
            putSize(out, utf8.length);
            out.put(utf8);
        }

        private static ByteBuffer encodeDirectRenderCall(String method, Map<?, ?> args) {
            byte[] methodUtf8 = method.getBytes(StandardCharsets.UTF_8);
            int total = 1 + sizeBytes(methodUtf8.length) + methodUtf8.length + 2;
            for (Map.Entry<?, ?> entry : args.entrySet()) {
                byte[] keyUtf8 = ((String) entry.getKey()).getBytes(StandardCharsets.UTF_8);
                total += 1 + sizeBytes(keyUtf8.length) + keyUtf8.length;
                Object value = entry.getValue();
                if (value instanceof Integer) {
                    total += 5;
                } else if (value instanceof byte[] bytes) {
                    total += 1 + sizeBytes(bytes.length) + bytes.length;
                } else {
                    throw new IllegalArgumentException("unsupported");
                }
            }
            // Match Flutter C++ StandardMethodCodec: encode straight into a direct ByteBuffer without 2x heap array growth.
            ByteBuffer out = ByteBuffer.allocateDirect(total).order(ByteOrder.LITTLE_ENDIAN);
            out.put((byte) 7);
            putSize(out, methodUtf8.length);
            out.put(methodUtf8);
            out.put((byte) 13);
            putSize(out, args.size());
            for (Map.Entry<?, ?> entry : args.entrySet()) {
                putString(out, (String) entry.getKey());
                Object value = entry.getValue();
                if (value instanceof Integer num) {
                    out.put((byte) 3);
                    out.putInt(num);
                } else if (value instanceof byte[] bytes) {
                    out.put((byte) 8);
                    putSize(out, bytes.length);
                    out.put(bytes);
                }
            }
            out.flip();
            return out;
        }

        static void verifyDirectCodecParity() {
            Map<String, Object> sample = renderArgs(7, new byte[]{37, 80, 68, 70, 45}, 1);
            ByteBuffer expected = StandardMethodCodec.INSTANCE.encodeMethodCall(new MethodCall("render", sample));
            expected.flip();
            ByteBuffer actual = encodeDirectRenderCall("render", sample);
            byte[] expectedBytes = new byte[expected.remaining()];
            expected.get(expectedBytes);
            byte[] actualBytes = new byte[actual.remaining()];
            actual.get(actualBytes);
            if (!Arrays.equals(expectedBytes, actualBytes)) {
                throw new AssertionError("direct-codec-parity");
            }
        }

        CallOutcome invoke(String method, Object arguments) {
            ByteBuffer encoded;
            if ("render".equals(method) && arguments instanceof Map<?, ?> map) {
                encoded = encodeDirectRenderCall(method, map);
            } else {
                encoded = StandardMethodCodec.INSTANCE.encodeMethodCall(new MethodCall(method, arguments));
                encoded.position(0);
            }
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
            String memory = verifyPreviewLifecycle();
            outcome.putString("memory", memory);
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

    private static String snapshotMemory(String label) {
        Runtime rt = Runtime.getRuntime();
        long usedKb = (rt.totalMemory() - rt.freeMemory()) / 1024;
        long maxKb = rt.maxMemory() / 1024;
        long nativeKb = Debug.getNativeHeapAllocatedSize() / 1024;
        return label + "(heap=" + usedKb + "/" + maxKb + "KB,native=" + nativeKb + "KB)";
    }

    private String verifyPreviewLifecycle() throws Exception {
        if (PreviewChannel.TIMEOUT_MS != 12_000) throw new AssertionError("default-timeout");
        if (DocumentReader.MAX_BYTES != 4 * 1024 * 1024) throw new AssertionError("max-bytes");
        if (PreviewChannel.availablePermits() != 1) throw new AssertionError("initial-permits");
        TestMessenger.verifyDirectCodecParity();

        var telemetry = new StringBuilder();
        telemetry.append(snapshotMemory("start"));

        Context target = getTargetContext();
        Context baseApp = target.getApplicationContext();
        var trackingApp = new TrackingAppContext(baseApp != null ? baseApp : target);
        var activityContext = new ActivityLikeContext(target, trackingApp);
        var messenger = new TestMessenger();

        final PreviewChannel[] holder = new PreviewChannel[1];
        runOnMainSync(() -> holder[0] = new PreviewChannel(activityContext, messenger));
        PreviewChannel channel = holder[0];

        try {
            byte[] jpeg = jpegBytes(2500, 300, Color.BLUE);
            byte[] largeJpeg = jpegBytes(3200, 2400, Color.GREEN);
            byte[] singlePdf = pdf(1);
            byte[] multiPdf = pdf(2);
            byte[] maxBoundaryPdf = paddedPdf(DocumentReader.MAX_BYTES);
            byte[] encryptedPdf = encryptedPdf();

            // 1-4. JPEG, high-res JPEG, single-page PDF, and multi-page PDF.
            checkChannelRender(messenger, 1, jpeg, 0, 1, Color.BLUE);
            checkInvariants(activityContext, trackingApp, 1, 1);

            checkChannelRender(messenger, 2, largeJpeg, 0, 1, Color.GREEN);
            checkInvariants(activityContext, trackingApp, 2, 2);
            telemetry.append(";").append(snapshotMemory("afterLargeJpeg"));

            checkChannelRender(messenger, 3, singlePdf, 0, 1, Color.RED);
            checkInvariants(activityContext, trackingApp, 3, 3);

            checkChannelRender(messenger, 4, multiPdf, 1, 2, Color.BLUE);
            checkInvariants(activityContext, trackingApp, 4, 4);

            checkChannelRender(messenger, 5, multiPdf, 0, 2, Color.RED);
            checkInvariants(activityContext, trackingApp, 5, 5);

            // 5. Document at exact 4 MiB boundary (MAX_BYTES).
            checkChannelRender(messenger, 6, maxBoundaryPdf, 0, 1, Color.RED);
            checkInvariants(activityContext, trackingApp, 6, 6);
            telemetry.append(";").append(snapshotMemory("afterMaxBytes"));
            maxBoundaryPdf = null;

            // 6-8. Over 4 MiB (MAX_BYTES + 1), corrupted PDF, password-protected PDF, and input bounds.
            expectPreviewError(messenger.invoke("render", renderArgs(7, new byte[DocumentReader.MAX_BYTES + 1], 0)));
            telemetry.append(";").append(snapshotMemory("afterOverMax"));

            expectPreviewError(messenger.invoke("render", renderArgs(8, new byte[]{37, 80, 68, 70, 45}, 0)));
            flushMain();
            checkInvariants(activityContext, trackingApp, 7, 7);

            expectPreviewError(messenger.invoke("render", renderArgs(9, encryptedPdf, 0)));
            flushMain();
            checkInvariants(activityContext, trackingApp, 8, 8);

            expectPreviewError(messenger.invoke("render", renderArgs(10, singlePdf, -1)));
            expectPreviewError(messenger.invoke("render", renderArgs(11, new byte[]{1, 2}, 0)));
            Object unknown = messenger.invoke("unknown", null).awaitResult(5);
            if (unknown != CallOutcome.NOT_IMPLEMENTED) throw new AssertionError("not-implemented");
            checkInvariants(activityContext, trackingApp, 8, 8);

            // 9. Repeated consecutive renders for memory stability.
            for (int i = 0; i < 6; i++) {
                byte[] doc = (i % 2 == 0) ? multiPdf : jpeg;
                int page = (i % 2 == 0) ? (i % 4 == 0 ? 0 : 1) : 0;
                int expectedPages = (i % 2 == 0) ? 2 : 1;
                int expectedColor = (i % 2 == 0) ? (page == 0 ? Color.RED : Color.BLUE) : Color.BLUE;
                checkChannelRender(messenger, 100 + i, doc, page, expectedPages, expectedColor);
                checkInvariants(activityContext, trackingApp, 9 + i, 9 + i);
            }
            telemetry.append(";").append(snapshotMemory("afterLoop"));

            // 10-12. Cancellation, duplicate cancel, active limit, late callbacks, and substitution.
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome cancelledRender = messenger.invoke("render", renderArgs(200, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("stall-bind");
            if (PreviewChannel.availablePermits() != 0) throw new AssertionError("permit-held");

            expectPreviewError(messenger.invoke("render", renderArgs(201, singlePdf, 0)));

            ServiceConnection cancelledConn = trackingApp.lastStalled;
            CallOutcome cancel1 = messenger.invoke("cancel", cancelArgs(200));
            CallOutcome cancel2 = messenger.invoke("cancel", cancelArgs(200));
            if (cancel1.awaitResult(5) != null || cancel1.replyCount.get() != 1) throw new AssertionError("cancel-1");
            if (cancel2.awaitResult(5) != null || cancel2.replyCount.get() != 1) throw new AssertionError("cancel-2");
            expectPreviewError(cancelledRender);
            checkInvariants(activityContext, trackingApp, 15, 15);

            trackingApp.mode = BindMode.NORMAL;
            runOnMainSync(() -> {
                cancelledConn.onServiceConnected(new ComponentName(trackingApp, PreviewService.class), new Binder());
                cancelledConn.onServiceDisconnected(new ComponentName(trackingApp, PreviewService.class));
            });
            checkChannelRender(messenger, 202, multiPdf, 1, 2, Color.BLUE);
            if (cancelledRender.replyCount.get() != 1) throw new AssertionError("cancelled-single-reply");
            checkInvariants(activityContext, trackingApp, 16, 16);

            // Unexpected disconnection / binding death / null binding idempotency.
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome disconnectedRender = messenger.invoke("render", renderArgs(203, singlePdf, 0));
            if (!trackingApp.bindLatch.await(5, TimeUnit.SECONDS)) throw new AssertionError("disconnect-bind");
            ServiceConnection droppedConn = trackingApp.lastStalled;
            runOnMainSync(() -> {
                ComponentName cn = new ComponentName(trackingApp, PreviewService.class);
                droppedConn.onServiceDisconnected(cn);
                droppedConn.onBindingDied(cn);
                droppedConn.onNullBinding(cn);
            });
            expectPreviewError(disconnectedRender);
            checkInvariants(activityContext, trackingApp, 17, 17);

            // bindService returning false and unbindService throwing IllegalArgumentException without killing main.
            trackingApp.mode = BindMode.BIND_FALSE_ONCE;
            expectPreviewError(messenger.invoke("render", renderArgs(204, singlePdf, 0)));
            flushMain();
            if (PreviewChannel.availablePermits() != 1) throw new AssertionError("bind-false-permit");

            trackingApp.mode = BindMode.THROW_ON_UNBIND_ONCE;
            checkChannelRender(messenger, 205, singlePdf, 0, 1, Color.RED);
            flushMain();
            if (PreviewChannel.availablePermits() != 1 || trackingApp.activeCount() != 0) {
                throw new AssertionError("unbind-exception-recovery");
            }
        } finally {
            runOnMainSync(channel::dispose);
        }

        // 13. Timeout with late callbacks and active dispose() + channel recreation.
        var timeoutMessenger = new TestMessenger();
        final PreviewChannel[] shortHolder = new PreviewChannel[1];
        runOnMainSync(() -> shortHolder[0] = new PreviewChannel(activityContext, timeoutMessenger, null, 80));
        PreviewChannel shortChannel = shortHolder[0];
        try {
            byte[] singlePdf = pdf(1);
            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome timedOut = timeoutMessenger.invoke("render", renderArgs(300, singlePdf, 0));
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

            trackingApp.bindLatch = new CountDownLatch(1);
            trackingApp.mode = BindMode.STALL;
            CallOutcome disposedRender = timeoutMessenger.invoke("render", renderArgs(301, singlePdf, 0));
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

        // Consecutive render on recreated PreviewChannel + residual temp file check.
        var finalMessenger = new TestMessenger();
        final PreviewChannel[] finalHolder = new PreviewChannel[1];
        trackingApp.mode = BindMode.NORMAL;
        runOnMainSync(() -> finalHolder[0] = new PreviewChannel(activityContext, finalMessenger));
        try {
            checkChannelRender(finalMessenger, 400, pdf(1), 0, 1, Color.RED);
        } finally {
            runOnMainSync(finalHolder[0]::dispose);
        }

        // 14-15. No leaked connections, permits, or temp files + final memory snapshot.
        if (activityContext.directBindOrUnbind.get() != 0) throw new AssertionError("activity-context-misuse");
        if (trackingApp.mismatchedUnbinds.get() != 0) throw new AssertionError("mismatched-unbinds");
        if (trackingApp.activeCount() != 0) throw new AssertionError("leaked-connections");
        if (PreviewChannel.availablePermits() != 1) throw new AssertionError("final-permits");
        String[] leftovers = trackingApp.getCacheDir().list((dir, name) -> name.startsWith("preview-"));
        if (leftovers == null || leftovers.length != 0) throw new AssertionError("temporary-file");
        telemetry.append(";").append(snapshotMemory("end"));
        return telemetry.toString();
    }

    private static byte[] jpegBytes(int width, int height, int color) {
        var out = new ByteArrayOutputStream();
        Bitmap source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            source.eraseColor(color);
            source.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } finally {
            source.recycle();
        }
        return out.toByteArray();
    }

    private static byte[] paddedPdf(int targetSize) throws IOException {
        byte[] base = pdf(1);
        String text = new String(base, StandardCharsets.ISO_8859_1);
        int eof = text.lastIndexOf("%%EOF");
        if (eof < 0) throw new AssertionError("pdf-eof");
        byte[] prefix = text.substring(0, eof).getBytes(StandardCharsets.ISO_8859_1);
        byte[] suffix = text.substring(eof).getBytes(StandardCharsets.ISO_8859_1);
        int pad = targetSize - prefix.length - suffix.length - 2;
        if (pad <= 0) throw new AssertionError("pdf-pad");
        byte[] result = new byte[targetSize];
        System.arraycopy(prefix, 0, result, 0, prefix.length);
        result[prefix.length] = '%';
        Arrays.fill(result, prefix.length + 1, prefix.length + 1 + pad, (byte) '0');
        result[prefix.length + 1 + pad] = '\n';
        System.arraycopy(suffix, 0, result, prefix.length + 2 + pad, suffix.length);
        return result;
    }

    private static byte[] encryptedPdf() {
        String body = "%PDF-1.4\n"
                + "1 0 obj<< /Type /Catalog /Pages 2 0 R >>endobj\n"
                + "2 0 obj<< /Type /Pages /Count 1 /Kids [3 0 R] >>endobj\n"
                + "3 0 obj<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] >>endobj\n"
                + "4 0 obj<< /Filter /Standard /V 2 /R 3 /Length 128 /P -4 /O <00> /U <00> >>endobj\n";
        int o1 = body.indexOf("1 0 obj");
        int o2 = body.indexOf("2 0 obj");
        int o3 = body.indexOf("3 0 obj");
        int o4 = body.indexOf("4 0 obj");
        int xref = body.length();
        String full = body + "xref\n0 5\n0000000000 65535 f \n"
                + String.format("%010d 00000 n \n%010d 00000 n \n%010d 00000 n \n%010d 00000 n \n", o1, o2, o3, o4)
                + "trailer<< /Size 5 /Root 1 0 R /Encrypt 4 0 R >>\nstartxref\n" + xref + "\n%%EOF\n";
        return full.getBytes(StandardCharsets.US_ASCII);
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
