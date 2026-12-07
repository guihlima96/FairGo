package br.fairgo.driver;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.IBinder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class PreviewInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Context context = getTargetContext();
        var queue = new ArrayBlockingQueue<IBinder>(1);
        var connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) { queue.offer(binder); }
            public void onServiceDisconnected(ComponentName name) {}
        };
        boolean bound = false;
        Bundle outcome = new Bundle();
        int status = Activity.RESULT_CANCELED;
        try {
            bound = context.bindService(new Intent(context, PreviewService.class), connection, Context.BIND_AUTO_CREATE);
            IBinder binder = queue.poll(15, TimeUnit.SECONDS);
            if (!bound || binder == null) throw new AssertionError("bind");
            var jpeg = new ByteArrayOutputStream();
            Bitmap source = Bitmap.createBitmap(2500, 300, Bitmap.Config.ARGB_8888);
            try {
                source.eraseColor(Color.BLUE);
                source.compress(Bitmap.CompressFormat.JPEG, 90, jpeg);
            } finally { source.recycle(); }
            check(context,binder,jpeg.toByteArray(),0,1,Color.BLUE);
            check(context,binder,pdf(1),0,1,Color.RED);
            byte[] multiple = pdf(2);
            check(context,binder,multiple,1,2,Color.BLUE);
            check(context,binder,multiple,0,2,Color.RED);
            try {
                PreviewChannel.render(context,binder,new byte[]{37,80,68,70,45},0);
                throw new AssertionError("invalid accepted");
            } catch (IOException expected) {}
            String[] leftovers = context.getCacheDir().list((dir,name) -> name.startsWith("preview-"));
            if (leftovers == null || leftovers.length != 0) throw new AssertionError("temporary file");
            outcome.putString("preview","passed");
            status = Activity.RESULT_OK;
        } catch (Throwable failure) {
            outcome.putString("preview",failure.getClass().getSimpleName());
        } finally {
            if (bound) context.unbindService(connection);
            finish(status,outcome);
        }
    }

    private static byte[] pdf(int pages) throws IOException {
        var doc = new PdfDocument();
        try {
            for (int i=0;i<pages;i++) {
                var page = doc.startPage(new PdfDocument.PageInfo.Builder(200,300,i+1).create());
                page.getCanvas().drawColor(i==0 ? Color.RED : Color.BLUE);
                doc.finishPage(page);
            }
            var bytes = new ByteArrayOutputStream();
            doc.writeTo(bytes);
            return bytes.toByteArray();
        } finally { doc.close(); }
    }

    private static void check(Context context, IBinder binder, byte[] bytes, int page, int count, int expected) throws Exception {
        var result = PreviewChannel.render(context,binder,bytes,page);
        if (!Integer.valueOf(count).equals(result.get("pages"))) throw new AssertionError("count");
        byte[] encoded = (byte[]) result.get("image");
        Bitmap decoded = BitmapFactory.decodeByteArray(encoded,0,encoded.length);
        try {
            if (Math.max(decoded.getWidth(),decoded.getHeight()) > 1200) throw new AssertionError("dimensions");
            int actual = decoded.getPixel(decoded.getWidth()/2,decoded.getHeight()/2);
            if (Math.abs(Color.red(actual)-Color.red(expected))>4 ||
                Math.abs(Color.blue(actual)-Color.blue(expected))>4) throw new AssertionError("page content");
        } finally { decoded.recycle(); }
    }
}
