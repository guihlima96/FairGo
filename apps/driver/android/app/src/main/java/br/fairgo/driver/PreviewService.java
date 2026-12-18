package br.fairgo.driver;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.io.OutputStream;

/** Only anonymous descriptors cross into this isolated, permissionless process. */
public final class PreviewService extends Service {
    static final int RENDER = IBinder.FIRST_CALL_TRANSACTION;
    static final String INTERFACE = "br.fairgo.driver.preview";
    private static final int EDGE = 1200;

    @Override public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override protected synchronized boolean onTransact(int code, Parcel in, Parcel out, int flags)
                    throws android.os.RemoteException {
                if (code != RENDER) return super.onTransact(code, in, out, flags);
                in.enforceInterface(INTERFACE);
                int index = in.readInt();
                boolean pdf = in.readInt() == 1;
                int pages = 0;
                try (var source = ParcelFileDescriptor.CREATOR.createFromParcel(in);
                     var target = new ParcelFileDescriptor.AutoCloseOutputStream(
                             ParcelFileDescriptor.CREATOR.createFromParcel(in))) {
                    if (source.getStatSize() <= 0 || source.getStatSize() > DocumentReader.MAX_BYTES)
                        throw new IOException();
                    pages = pdf ? pdf(source, index, target) : jpeg(source, index, target);
                } catch (Exception | OutOfMemoryError ignored) {
                    pages = 0;
                }
                out.writeNoException();
                out.writeInt(pages);
                return true;
            }
        };
    }

    private static int pdf(ParcelFileDescriptor source, int index, OutputStream target) throws IOException {
        // PdfRenderer takes ownership of its descriptor.
        try (var copy = ParcelFileDescriptor.dup(source.getFileDescriptor());
             var renderer = new PdfRenderer(copy);
             var page = renderer.openPage(index)) {
            int w = page.getWidth(), h = page.getHeight();
            if (w <= 0 || h <= 0) throw new IOException();
            double scale = EDGE / (double) Math.max(w,h);
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1,(int)(w*scale)),
                    Math.max(1,(int)(h*scale)), Bitmap.Config.ARGB_8888);
            try {
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                encode(bitmap, target);
            } finally { bitmap.recycle(); }
            return renderer.getPageCount();
        }
    }

    private static int jpeg(ParcelFileDescriptor source, int index, OutputStream target) throws IOException {
        if (index != 0) throw new IOException();
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            orientation = new ExifInterface(source.getFileDescriptor())
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            // Sem metadados EXIF legíveis; mantém orientação original.
        } finally {
            try {
                Os.lseek(source.getFileDescriptor(), 0, OsConstants.SEEK_SET);
            } catch (ErrnoException ignored) {
                // Streams não posicionáveis falharão na leitura seguinte se necessário.
            }
        }
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFileDescriptor(source.getFileDescriptor(), null, options);
        if (!"image/jpeg".equals(options.outMimeType) || options.outWidth <= 0 || options.outHeight <= 0)
            throw new IOException();
        long side = Math.max(options.outWidth, options.outHeight);
        options.inSampleSize = 1;
        while ((side + options.inSampleSize - 1) / options.inSampleSize > EDGE)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFileDescriptor(source.getFileDescriptor(), null, options);
        if (bitmap == null) throw new IOException();
        Bitmap oriented = applyExifOrientation(bitmap, orientation);
        if (oriented != bitmap) bitmap.recycle();
        try { encode(oriented, target); } finally { oriented.recycle(); }
        return 1;
    }

    private static Bitmap applyExifOrientation(Bitmap bitmap, int orientation) {
        var matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f);
            case ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f);
            case ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
            }
            case ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f);
            case ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
            }
            case ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f);
            default -> { return bitmap; }
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private static void encode(Bitmap bitmap, OutputStream target) throws IOException {
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, target)) throw new IOException();
    }
}
