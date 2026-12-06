package br.fairgo.driver;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Uses the application resolver so an unresponsive provider cannot retain the Activity. */
final class SafDocument implements DocumentReader.Source {
    private final ContentResolver resolver;
    private final Uri uri;
    private final CancellationSignal signal = new CancellationSignal();
    private final AtomicReference<InputStream> opened = new AtomicReference<>();

    SafDocument(ContentResolver resolver, Uri uri) {
        this.resolver = resolver;
        this.uri = uri;
    }

    @Override public InputStream open() throws IOException {
        var descriptor = resolver.openAssetFileDescriptor(uri, "r", signal);
        if (descriptor == null) throw new IOException();
        InputStream raw;
        try {
            raw = descriptor.createInputStream();
        } catch (IOException | RuntimeException ex) {
            descriptor.close();
            throw ex;
        }
        var stream = new FilterInputStream(raw) {
            final AtomicBoolean closed = new AtomicBoolean();
            @Override public void close() throws IOException {
                if (closed.compareAndSet(false, true)) {
                    try { super.close(); } finally { opened.compareAndSet(this, null); }
                }
            }
        };
        opened.set(stream);
        if (signal.isCanceled()) {
            stream.close();
            throw new IOException();
        }
        return stream;
    }

    @Override public String name() {
        try (var cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        }
        return "Documento PDF";
    }

    @Override public void cancel() {
        try { signal.cancel(); } finally {
            InputStream stream = opened.get();
            if (stream != null) {
                try { stream.close(); } catch (IOException ignored) {}
            }
        }
    }
}
