package br.fairgo.driver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/** start, cancel, dispose and completion run on the same event loop. */
final class DocumentReader {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int TIMEOUT_MS = 15_000;
    // One outstanding provider across Activity recreation, including cancellation cleanup.
    private static final Semaphore SLOT = new Semaphore(1);
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final ExecutorService ABORT = Executors.newSingleThreadExecutor();

    interface Source {
        InputStream open() throws IOException;
        String name() throws IOException;
        void cancel();
    }

    interface Events {
        void post(Runnable task);
        Runnable deadline(Runnable task, int millis); // returns timer removal
    }

    interface Reply { void finish(String error, String name, byte[] bytes); }

    private static final class Job {
        final Source source;
        final AtomicInteger participants = new AtomicInteger(1);
        volatile boolean cancelled;
        Reply reply;
        Runnable removeTimer;
        Job(Source source, Reply reply) { this.source = source; this.reply = reply; }
        void leave() { if (participants.decrementAndGet() == 0) SLOT.release(); }
    }

    private final Events events;
    private Job active;
    private boolean disposed;

    DocumentReader(Events events) { this.events = events; }

    void start(Source source, Reply reply) {
        if (disposed) return;
        if (active != null || !SLOT.tryAcquire()) {
            reply.finish("busy", null, null);
            return;
        }
        Job job = new Job(source, reply);
        active = job;
        job.removeTimer = events.deadline(() -> abort(job, "timeout"), TIMEOUT_MS);
        WORK.execute(() -> read(job));
    }

    private void read(Job job) {
        String error = null;
        byte[] bytes = null;
        String name = null;
        try {
            if (job.cancelled) return;
            try (InputStream in = job.source.open()) {
                if (in == null) throw new IOException();
                var out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                while (!job.cancelled) {
                    int count = in.read(buffer);
                    if (count < 0) break;
                    if (count == 0) throw new IOException();
                    if (count > MAX_BYTES - out.size()) {
                        error = "size";
                        break;
                    }
                    out.write(buffer, 0, count);
                }
                if (!job.cancelled && error == null) bytes = out.toByteArray();
            }
            if (!job.cancelled && error == null) name = job.source.name();
        } catch (IOException | RuntimeException ignored) {
            error = "document";
        } finally {
            job.leave();
        }
        if (job.cancelled) return;
        String code = error, filename = name;
        byte[] data = bytes;
        events.post(() -> finish(job, code, filename, data));
    }

    boolean isReading() { return active != null; }

    void cancel() { if (active != null) abort(active, null); }

    void dispose() {
        disposed = true;
        cancel();
    }

    private void abort(Job job, String code) {
        if (active != job) return;
        job.cancelled = true;
        // If the worker has already left, no provider operation needs interrupting.
        if (job.participants.getAndUpdate(n -> n == 0 ? 0 : n + 1) != 0) {
            ABORT.execute(() -> {
                try { job.source.cancel(); } catch (RuntimeException ignored) {
                    // Disconnected providers can also fail during cancellation.
                } finally { job.leave(); }
            });
        }
        finish(job, code, null, null);
    }

    private void finish(Job job, String code, String name, byte[] data) {
        if (active != job) return;
        active = null;
        job.removeTimer.run();
        Reply reply = job.reply;
        job.reply = null;
        if (!disposed) reply.finish(code, name, data);
    }
}
