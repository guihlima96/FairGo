package br.fairgo.driver;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.MethodChannel;

public class MainActivity extends FlutterActivity {
    private static final String ALIAS = "fairgo.driver.session.v1";
    private static final String STORE = "AndroidKeyStore";

    private ForegroundLocation location;

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == ForegroundLocation.PERMISSION_REQUEST && location != null)
            location.permissionsReturned(results.length > 0);
    }

    @Override protected void onStop() {
        if (location != null) location.cancel();
        super.onStop();
    }

    private MethodChannel.Result picker;
    @Override protected void onActivityResult(int request, int status, android.content.Intent data) {
        super.onActivityResult(request,status,data);
        if (request!=4731 || picker==null) return;
        final var reply=picker;
        picker=null;
        if(status!=RESULT_OK || data==null || data.getData()==null){reply.success(null);return;}
        var uri=data.getData();
        if(!"content".equals(uri.getScheme())){reply.error("document","Documento indisponível",null);return;}
        new Thread(()->{
            try(var in=getContentResolver().openInputStream(uri);
                var out=new java.io.ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];
                int n;
                while((n=in.read(buffer))!=-1){
                    if(out.size()+n>4194304){runOnUiThread(()->reply.error("size","Máximo 4 MiB",null));return;}
                    out.write(buffer,0,n);
                }
                String name="Documento PDF";
                try(var cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(cursor!=null && cursor.moveToFirst() && cursor.getString(0)!=null) name=cursor.getString(0);
                }
                var result=new java.util.HashMap<String,Object>();
                result.put("nome",name);result.put("bytes",out.toByteArray());
                runOnUiThread(()->reply.success(result));
            }catch(Exception e){runOnUiThread(()->reply.error("document","Documento indisponível",null));}
        }).start();
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    @Override public void configureFlutterEngine(FlutterEngine engine) {
        super.configureFlutterEngine(engine);
        location = new ForegroundLocation(this);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), "br.fairgo.driver/location")
            .setMethodCallHandler((call, result) -> {
                switch (call.method) {
                    case "current": location.current(result); break;
                    case "cancel": location.cancel(); result.success(null); break;
                    default: result.notImplemented();
                }
            });
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(),"br.fairgo.driver/pdf")
            .setMethodCallHandler((call,result)->{
                if(!"select".equals(call.method)){result.notImplemented();return;}
                if(picker!=null){result.error("busy","Seleção em andamento",null);return;}
                picker=result;
                try {
                    startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("application/pdf"),4731);
                } catch(android.content.ActivityNotFoundException e){picker=null;result.error("document","Seletor indisponível",null);}
            });
        AtomicFile file = new AtomicFile(new File(getNoBackupFilesDir(), "driver-session"));
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), "br.fairgo.driver/session")
            .setMethodCallHandler((call, result) -> {
                try {
                    switch (call.method) {
                        case "save": {
                            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                            cipher.init(Cipher.ENCRYPT_MODE, key());
                            byte[] encrypted = cipher.doFinal(((String) call.arguments).getBytes(StandardCharsets.UTF_8));
                            FileOutputStream out = file.startWrite();
                            try {
                                out.write(cipher.getIV());
                                out.write(encrypted);
                                file.finishWrite(out);
                            } catch (Exception ex) {
                                file.failWrite(out);
                                throw ex;
                            }
                            break;
                        }
                        case "read": {
                            if (file.getBaseFile().exists()) {
                                byte[] bytes = file.readFully();
                                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                                cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, bytes, 0, 12));
                                result.success(new String(cipher.doFinal(Arrays.copyOfRange(bytes, 12, bytes.length)), StandardCharsets.UTF_8));
                                return;
                            }
                            break;
                        }
                        case "clear":
                            file.delete();
                            if (file.getBaseFile().exists()) throw new java.io.IOException();
                            break;
                        default: result.notImplemented(); return;
                    }
                    result.success(null);
                } catch (Exception ex) {
                    result.error("session_storage", "Armazenamento indisponível.", null);
                }
            });
    }
}
