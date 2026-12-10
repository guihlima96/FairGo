package br.fairgo.driver;

import java.io.File;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.MethodChannel;

public class MainActivity extends FlutterActivity {

    private ForegroundLocation location;

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (ForegroundLocation.handlesPermissionRequest(request) && location != null)
            location.permissionsReturned(request, results.length > 0);
    }

    @Override protected void onStop() {
        if (location != null) location.cancel();
        super.onStop();
    }

    private MethodChannel.Result picker;
    private MethodChannel documentChannel;
    private DocumentReader documents;
    private PreviewChannel previews;

    private static DocumentReader createReader() {
        var main = new android.os.Handler(android.os.Looper.getMainLooper());
        return new DocumentReader(new DocumentReader.Events() {
            public void post(Runnable task) { main.post(task); }
            public Runnable deadline(Runnable task, int millis) {
                main.postDelayed(task, millis);
                return () -> main.removeCallbacks(task);
            }
        });
    }

    private void detachDocuments() {
        if (previews != null) { previews.dispose(); previews = null; }
        if (documents != null) documents.dispose();
        if (documentChannel != null) documentChannel.setMethodCallHandler(null);
        picker = null;
    }

    @Override public void cleanUpFlutterEngine(FlutterEngine engine) {
        detachDocuments();
        super.cleanUpFlutterEngine(engine);
    }

    private File captureFile;
    private static final int CAMERA = 5050;

    private File photoFile() {
        return new File(new File(getCacheDir(), "profile-camera"), "capture.jpg");
    }

    @Override protected void onDestroy() {
        if (location != null) location.cancel();
        detachDocuments();
        if (captureFile != null) captureFile.delete();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request, int status, android.content.Intent data) {
        super.onActivityResult(request,status,data);
        if (request == CAMERA) {
            if (picker == null || captureFile == null) return;
            var reply = picker;
            var file = captureFile;
            picker = null;
            captureFile = null;
            try {
                if (status != RESULT_OK) { reply.success(null); return; }
                if (file.length() > 4194304) { reply.error("size", "Máximo 4 MiB", null); return; }
                try (var input = new java.io.FileInputStream(file)) {
                    var bytes = new byte[(int)file.length()];
                    new java.io.DataInputStream(input).readFully(bytes);
                    var value = new java.util.HashMap<String,Object>();
                    value.put("nome", "Foto de perfil");
                    value.put("bytes", bytes);
                    reply.success(value);
                }
            } catch (java.io.IOException e) { reply.error("camera", "Captura indisponível", null); }
            finally { file.delete(); }
            return;
        }
        if (request!=4731 || picker==null) return;
        final var reply=picker;
        picker=null;
        if(status!=RESULT_OK || data==null || data.getData()==null){reply.success(null);return;}
        var uri=data.getData();
        if(!"content".equals(uri.getScheme())){reply.error("document","Documento indisponível",null);return;}
        documents.start(new SafDocument(getApplicationContext().getContentResolver(), uri), (code, name, bytes) -> {
            if (code != null) {
                String message = switch (code) {
                    case "size" -> "Máximo 4 MiB";
                    case "timeout" -> "Tempo de leitura excedido";
                    case "busy" -> "Leitura em andamento";
                    default -> "Documento indisponível";
                };
                reply.error("timeout".equals(code) ? "document" : code, message, null);
            } else if (bytes == null) {
                reply.success(null);
            } else {
                var result = new java.util.HashMap<String,Object>();
                result.put("nome", name);
                result.put("bytes", bytes);
                reply.success(result);
            }
        });
    }

    @Override public void configureFlutterEngine(FlutterEngine engine) {
        super.configureFlutterEngine(engine);
        previews = new PreviewChannel(this, engine.getDartExecutor().getBinaryMessenger());
        engine.getPlatformViewsController().getRegistry().registerViewFactory("br.fairgo.driver/map",
            new DriverMap(engine.getDartExecutor().getBinaryMessenger(), getLifecycle()));
        photoFile().delete();
        location = new ForegroundLocation(this);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), "br.fairgo.driver/location")
            .setMethodCallHandler((call, result) -> {
                switch (call.method) {
                    case "current": location.current(result); break;
                    case "cancel": location.cancel(); result.success(null); break;
                    default: result.notImplemented();
                }
            });
        documents = createReader();
        documentChannel = new MethodChannel(engine.getDartExecutor().getBinaryMessenger(),"br.fairgo.driver/pdf");
        documentChannel.setMethodCallHandler((call,result)->{
                if(!java.util.Arrays.asList("select","personal","camera").contains(call.method)){result.notImplemented();return;}
                if(picker!=null || documents.isReading()){result.error("busy","Seleção em andamento",null);return;}
                picker=result;
                try {
                    if ("camera".equals(call.method)) {
                        captureFile = photoFile();
                        captureFile.getParentFile().mkdirs();
                        captureFile.delete();
                        var uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName()+".camera", captureFile);
                        var intent = new android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
                        intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri);
                        intent.setClipData(android.content.ClipData.newRawUri("captura", uri));
                        intent.addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION | android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(intent, CAMERA);
                        return;
                    }
                    var intent = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("application/pdf");
                    if ("personal".equals(call.method)) {
                        boolean jpegOnly = Boolean.TRUE.equals(call.arguments);
                        intent.setType(jpegOnly ? "image/jpeg" : "*/*");
                        if (!jpegOnly) intent.putExtra(android.content.Intent.EXTRA_MIME_TYPES, new String[]{"image/jpeg","application/pdf"});
                    }
                    startActivityForResult(intent,4731);
                } catch(RuntimeException e){if(captureFile!=null){captureFile.delete();captureFile=null;}picker=null;result.error("document","Seletor indisponível",null);}
            });
        var session = new AndroidSessionStore(getNoBackupFilesDir());
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), "br.fairgo.driver/session")
            .setMethodCallHandler((call, result) -> {
                try {
                    switch (call.method) {
                        case "save": session.save((String) call.arguments); break;
                        case "read": result.success(session.read()); return;
                        case "clear": session.clear(); break;
                        default: result.notImplemented(); return;
                    }
                    result.success(null);
                } catch (Exception ex) {
                    result.error("session_storage", "Armazenamento indisponível.", null);
                }
            });
    }
}
