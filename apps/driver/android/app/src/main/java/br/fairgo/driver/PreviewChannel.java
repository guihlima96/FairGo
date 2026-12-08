package br.fairgo.driver;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

final class PreviewChannel {
    static final int TIMEOUT_MS = 12_000;
    private static final Semaphore SLOT = new Semaphore(1);
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context appContext;
    private final Intent serviceIntent;
    private final int timeoutMs;
    private final MethodChannel channel;
    private Job active;
    private boolean disposed;

    PreviewChannel(Context origin, BinaryMessenger messenger) {
        this(origin, messenger, null, TIMEOUT_MS);
    }

    PreviewChannel(Context origin, BinaryMessenger messenger, Intent customIntent, int timeoutMs) {
        Context resolved = origin.getApplicationContext();
        this.appContext = resolved != null ? resolved : origin;
        this.serviceIntent = customIntent != null ? customIntent : new Intent(this.appContext, PreviewService.class);
        this.timeoutMs = timeoutMs;
        this.channel = new MethodChannel(messenger, "br.fairgo.driver/preview");
        this.channel.setMethodCallHandler(this::handle);
    }

    static int availablePermits() {
        return SLOT.availablePermits();
    }

    private void handle(MethodCall call, MethodChannel.Result reply) {
        if (disposed) {
            reply.error("preview", "Prévia indisponível", null);
            return;
        }
        Integer id = call.argument("id");
        if ("cancel".equals(call.method)) {
            if (active != null && id != null && active.id == id) {
                active.finish(null);
            }
            reply.success(null);
            return;
        }
        if (!"render".equals(call.method)) {
            reply.notImplemented();
            return;
        }
        byte[] data = call.argument("bytes");
        Integer page = call.argument("page");
        if (id == null || page == null || page < 0 || data == null || data.length < 3 ||
                data.length > DocumentReader.MAX_BYTES || active != null || !SLOT.tryAcquire()) {
            reply.error("preview", "Prévia indisponível", null);
            return;
        }
        Job job = new Job(id, page, data, reply);
        active = job;
        job.start();
    }

    void dispose() {
        if (!Looper.getMainLooper().isCurrentThread()) {
            main.post(this::dispose);
            return;
        }
        if (disposed) return;
        disposed = true;
        channel.setMethodCallHandler(null);
        if (active != null) {
            active.finish(null);
        }
    }

    private final class Job implements ServiceConnection {
        final int id, page;
        private volatile byte[] data;
        private final AtomicBoolean slotReleased = new AtomicBoolean(false);
        private MethodChannel.Result reply;
        private boolean bound, workerScheduled;
        private volatile boolean closed;
        private final Runnable timeout = () -> finish(null);

        Job(int id, int page, byte[] data, MethodChannel.Result reply) {
            this.id = id;
            this.page = page;
            this.data = data;
            this.reply = reply;
        }

        void start() {
            main.postDelayed(timeout, timeoutMs);
            boolean accepted;
            try {
                accepted = appContext.bindService(serviceIntent, this, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException failure) {
                finish(null);
                return;
            }
            if (accepted) {
                bound = true;
                if (closed) {
                    unbindSafely();
                }
            } else {
                try {
                    appContext.unbindService(this);
                } catch (RuntimeException ignored) {
                    // ContextImpl may or may not have registered a dispatcher before returning false.
                }
                finish(null);
            }
        }

        private void releaseSlot() {
            if (slotReleased.compareAndSet(false, true)) {
                SLOT.release();
            }
        }

        private void unbindSafely() {
            if (!bound) return;
            bound = false;
            try {
                appContext.unbindService(this);
            } catch (RuntimeException ignored) {
                // Protects the main process if the OS already cleared a dead isolated service binding.
            }
        }

        private void failOnMain() {
            if (Looper.getMainLooper().isCurrentThread()) {
                finish(null);
            } else {
                main.post(() -> finish(null));
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) { failOnMain(); }
        @Override public void onBindingDied(ComponentName name) { failOnMain(); }
        @Override public void onNullBinding(ComponentName name) { failOnMain(); }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!Looper.getMainLooper().isCurrentThread()) {
                main.post(() -> onServiceConnected(name, binder));
                return;
            }
            if (closed || active != this || workerScheduled) return;
            if (binder == null) {
                finish(null);
                return;
            }
            try {
                IO.execute(() -> {
                    HashMap<String, Object> result = null;
                    byte[] payload = data;
                    data = null;
                    try {
                        if (!closed && payload != null) {
                            result = render(appContext, binder, payload, page);
                        }
                    } catch (Exception ignored) {
                        // Provider and parser diagnostics can contain document data.
                    } finally {
                        payload = null;
                        releaseSlot();
                    }
                    HashMap<String, Object> completed = result;
                    main.post(() -> finish(completed));
                });
                workerScheduled = true;
            } catch (RuntimeException failure) {
                finish(null);
            }
        }

        void finish(HashMap<String, Object> result) {
            if (!Looper.getMainLooper().isCurrentThread()) {
                main.post(() -> finish(result));
                return;
            }
            if (closed) return;
            closed = true;
            data = null;
            if (active == this) {
                active = null;
            }
            main.removeCallbacks(timeout);
            unbindSafely();
            if (!workerScheduled) {
                releaseSlot();
            }
            MethodChannel.Result target = reply;
            reply = null;
            if (target != null) {
                try {
                    if (result == null) {
                        target.error("preview", "Prévia indisponível", null);
                    } else {
                        target.success(result);
                    }
                } catch (RuntimeException ignored) {
                    // Engine messenger may already be detached during teardown.
                }
            }
        }
    }

    private static RandomAccessFile anonymousFile(Context context) throws IOException {
        File path = File.createTempFile("preview-", null, context.getCacheDir());
        var file = new RandomAccessFile(path, "rw");
        // Unlink while still empty. Even abrupt exit cannot leave document bytes at a path.
        if (!path.delete()) { file.close(); throw new IOException(); }
        return file;
    }

    static HashMap<String, Object> render(Context context, IBinder binder, byte[] data, int page) throws Exception {
        if (data.length > DocumentReader.MAX_BYTES) throw new IOException();
        boolean pdf = data[0] == '%';
        try (var input = anonymousFile(context); var output = anonymousFile(context);
             var src = ParcelFileDescriptor.dup(input.getFD()); var dst = ParcelFileDescriptor.dup(output.getFD())) {
            input.write(data);
            data = null;
            input.seek(0);
            Parcel request = Parcel.obtain(), response = Parcel.obtain();
            try {
                request.writeInterfaceToken(PreviewService.INTERFACE);
                request.writeInt(page);
                request.writeInt(pdf ? 1 : 0);
                src.writeToParcel(request, 0);
                dst.writeToParcel(request, 0);
                if (!binder.transact(PreviewService.RENDER, request, response, 0)) throw new IOException();
                response.readException();
                int pages = response.readInt();
                long length = output.length();
                if (pages <= page || length <= 0 || length > DocumentReader.MAX_BYTES) throw new IOException();
                output.seek(0);
                byte[] image = new byte[(int) length];
                output.readFully(image);
                var result = new HashMap<String, Object>();
                result.put("pages", pages);
                result.put("image", image);
                return result;
            } finally {
                request.recycle();
                response.recycle();
            }
        }
    }
}
