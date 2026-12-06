package br.fairgo.driver;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class DocumentReaderTest implements DocumentReader.Events {
    final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
    final DocumentReader reader = new DocumentReader(this);
    final List<String> replies = new ArrayList<>();
    Runnable timer;

    public void post(Runnable task) { queue.add(task); }
    public Runnable deadline(Runnable task, int millis) {
        check(millis == 15000);
        timer = task;
        return () -> timer = null;
    }

    static void check(boolean value) { if (!value) throw new AssertionError(); }

    void start(int size) {
        reader.start(new DocumentReader.Source() {
            public InputStream open() throws IOException {
                if (size < 0) throw new IOException();
                return new ByteArrayInputStream(new byte[size]);
            }
            public String name() { return "sample"; }
            public void cancel() {}
        }, (error, name, data) -> replies.add(error != null ? error :
                data == null ? "cancel" : name + data.length));
    }

    Runnable completion() throws InterruptedException {
        Runnable task = queue.poll(5, TimeUnit.SECONDS);
        check(task != null);
        return task;
    }

    void stalledProvider() throws Exception {
        var entered = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        reader.start(new DocumentReader.Source() {
            public InputStream open() throws IOException {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException();
                } catch (InterruptedException e) { throw new IOException(e); }
                return InputStream.nullInputStream();
            }
            public String name() { throw new AssertionError(); }
            public void cancel() { cancelled.countDown(); }
        }, (error, name, data) -> replies.add(error));
        check(entered.await(5, TimeUnit.SECONDS));
        timer.run();
        check(cancelled.await(5, TimeUnit.SECONDS));
        start(1);
        check(replies.equals(List.of("timeout", "busy")));
        release.countDown();
    }

    void run() throws Exception {
        start(DocumentReader.MAX_BYTES);
        completion().run();
        start(DocumentReader.MAX_BYTES + 1);
        completion().run();
        start(-1);
        completion().run();
        start(8);
        Runnable late = completion();
        start(1);
        timer.run();
        late.run();
        start(2);
        late = completion();
        reader.cancel();
        late.run();
        start(1);
        late = completion();
        reader.dispose();
        late.run();
        check(timer == null);
        check(replies.equals(List.of("sample4194304", "size", "document", "busy", "timeout", "cancel")));
    }

    public static void main(String[] args) {
        try {
            new DocumentReaderTest().run();
            new DocumentReaderTest().stalledProvider();
            System.out.println("DocumentReaderTest passed");
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }
}
