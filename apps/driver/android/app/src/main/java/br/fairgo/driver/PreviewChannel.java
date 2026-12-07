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
import io.flutter.plugin.common.MethodChannel;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

final class PreviewChannel {
    private static final Semaphore SLOT = new Semaphore(1);
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final MethodChannel channel;
    private Job active;

    PreviewChannel(Context context, BinaryMessenger messenger) {
        this.context = context.getApplicationContext();
        channel = new MethodChannel(messenger, "br.fairgo.driver/preview");
        channel.setMethodCallHandler((call, reply) -> {
            Integer id = call.argument("id");
            if (call.method.equals("cancel")) {
                if (active != null && id != null && active.id == id) active.finish(null);
                reply.success(null);
                return;
            }
            if (!call.method.equals("render")) { reply.notImplemented(); return; }
            byte[] data = call.argument("bytes");
            Integer page = call.argument("page");
            if (id == null || page == null || page < 0 || data == null || data.length < 3 ||
                    data.length > DocumentReader.MAX_BYTES || active != null || !SLOT.tryAcquire()) {
                reply.error("preview", "Prévia indisponível", null);
                return;
            }
            Job job = new Job(id, page, data, reply);
            active = job;
            main.postDelayed(job.timeout, 12000);
            try {
                job.bound = context.bindService(new Intent(context, PreviewService.class), job, Context.BIND_AUTO_CREATE);
                if (!job.bound) job.finish(null);
            } catch (RuntimeException failure) { job.finish(null); }
        });
    }

    void dispose() {
        channel.setMethodCallHandler(null);
        if (active != null) active.finish(null);
    }

    private final class Job implements ServiceConnection {
        final int id, page;
        final byte[] data;
        MethodChannel.Result reply;
        boolean bound, started;
        final Runnable timeout = () -> finish(null);

        Job(int id, int page, byte[] data, MethodChannel.Result reply) {
            this.id = id; this.page = page; this.data = data; this.reply = reply;
        }
        public void onServiceDisconnected(ComponentName name) { finish(null); }
        public void onBindingDied(ComponentName name) { finish(null); }
        public void onNullBinding(ComponentName name) { finish(null); }
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (active != this || started) return;
            started = true;
            IO.execute(() -> {
                HashMap<String,Object> result = null;
                try { result = render(context, binder, data, page); } catch (Exception ignored) {
                    // Provider and parser diagnostics can contain document data.
                } finally { SLOT.release(); }
                var completed = result;
                main.post(() -> finish(completed));
            });
        }
        void finish(HashMap<String,Object> result) {
            if (active != this) return;
            active = null;
            main.removeCallbacks(timeout);
            if (bound) context.unbindService(this);
            if (!started) SLOT.release();
            if (result == null) reply.error("preview","Prévia indisponível",null);
            else reply.success(result);
            reply = null;
        }
    }

    private static RandomAccessFile anonymousFile(Context context) throws IOException {
        File path = File.createTempFile("preview-", null, context.getCacheDir());
        var file = new RandomAccessFile(path, "rw");
        // Unlink while still empty. Even abrupt exit cannot leave document bytes at a path.
        if (!path.delete()) { file.close(); throw new IOException(); }
        return file;
    }

    static HashMap<String,Object> render(Context context, IBinder binder, byte[] data, int page) throws Exception {
        try (var input = anonymousFile(context); var output = anonymousFile(context);
             var src = ParcelFileDescriptor.dup(input.getFD()); var dst = ParcelFileDescriptor.dup(output.getFD())) {
            input.write(data);
            input.seek(0);
            Parcel request = Parcel.obtain(), response = Parcel.obtain();
            try {
                request.writeInterfaceToken(PreviewService.INTERFACE);
                request.writeInt(page);
                request.writeInt(data[0] == '%' ? 1 : 0);
                src.writeToParcel(request,0);
                dst.writeToParcel(request,0);
                if (!binder.transact(PreviewService.RENDER,request,response,0)) throw new IOException();
                response.readException();
                int pages = response.readInt();
                long length = output.length();
                if (pages <= page || length <= 0 || length > DocumentReader.MAX_BYTES) throw new IOException();
                output.seek(0);
                byte[] image = new byte[(int) length];
                output.readFully(image);
                var result = new HashMap<String,Object>();
                result.put("pages",pages); result.put("image",image);
                return result;
            } finally { request.recycle(); response.recycle(); }
        }
    }
}
