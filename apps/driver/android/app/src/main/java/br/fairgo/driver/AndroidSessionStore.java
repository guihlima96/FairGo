package br.fairgo.driver;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.json.JSONException;
import org.json.JSONObject;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

final class AndroidSessionStore {
    private static final String ALIAS = "fairgo.driver.session.v1";
    private static final String STORE = "AndroidKeyStore";
    private final EncryptedSession session;

    AndroidSessionStore(File directory) {
        var file = new AtomicFile(new File(directory, "driver-session"));
        session = new EncryptedSession(new EncryptedSession.Storage() {
            private boolean absent() {
                File base = file.getBaseFile();
                return Files.notExists(base.toPath()) && Files.notExists(new File(base + ".bak").toPath());
            }

            public byte[] read() throws IOException {
                try {
                    return file.readFully();
                } catch (FileNotFoundException failure) {
                    if (absent()) return null;
                    throw failure;
                }
            }

            public void write(byte[] data) throws IOException {
                var out = file.startWrite();
                try {
                    out.write(data);
                    file.finishWrite(out);
                } catch (IOException | RuntimeException failure) {
                    file.failWrite(out);
                    throw failure;
                }
            }

            public void clear() throws IOException {
                file.delete();
                if (!absent()) throw new IOException();
            }
        }, AndroidSessionStore::key);
    }

    private static KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store;
    }

    private static SecretKey key(boolean writing) throws Exception {
        var store = store();
        var key = (SecretKey) store.getKey(ALIAS, null);
        if (key != null) return key;
        if (!writing) throw new IOException();
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    String read() throws Exception {
        try {
            String value = session.read();
            if (value == null) return null;
            // Um marcador cifrado continua válido mesmo se o sistema recusar exclusões.
            if (new JSONObject(value).optBoolean("invalidada", false)) return null;
            if (isValidSessionPayload(value)) return value;
            session.clear();
            return null;
        } catch (KeyPermanentlyInvalidatedException | JSONException | DateTimeParseException invalid) {
            session.clear();
            return null;
        }
    }

    private static final java.util.regex.Pattern ACCESS_PATTERN =
            java.util.regex.Pattern.compile("^drv_[0-9a-f]{64}$");
    private static final java.util.regex.Pattern REFRESH_PATTERN =
            java.util.regex.Pattern.compile("^rfr_[0-9a-f]{64}$");

    static boolean isValidSessionPayload(String value) throws JSONException {
        var json = new JSONObject(value);
        if (!(json.opt("origin") instanceof String origin) || origin.isEmpty()
                || !(json.opt("token") instanceof String token) || token.isEmpty()
                || !(json.opt("expiraEm") instanceof String expiry)) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            if (Character.isWhitespace(token.charAt(i)) || Character.isISOControl(token.charAt(i))) {
                return false;
            }
        }
        Instant accessExpiry = Instant.parse(expiry);
        boolean hasRefresh = json.has("renovacao") && !json.isNull("renovacao");
        boolean hasRefreshExpiry = json.has("renovacaoExpiraEm") && !json.isNull("renovacaoExpiraEm");
        if (hasRefresh != hasRefreshExpiry) return false;
        if (hasRefresh) {
            if (!(json.opt("renovacao") instanceof String refresh)
                    || !REFRESH_PATTERN.matcher(refresh).matches()
                    || !ACCESS_PATTERN.matcher(token).matches()
                    || token.equals(refresh)
                    || !(json.opt("renovacaoExpiraEm") instanceof String refreshExpiry)) {
                return false;
            }
            Instant parsedRefreshExpiry = Instant.parse(refreshExpiry);
            if (parsedRefreshExpiry.isBefore(accessExpiry)) return false;
        }
        if (json.has("renovacaoIncerta") && !(json.opt("renovacaoIncerta") instanceof Boolean)) {
            return false;
        }
        if (json.has("renovacaoPendente") && !(json.opt("renovacaoPendente") instanceof Boolean)) {
            return false;
        }
        return true;
    }

    void save(String value) throws Exception {
        try {
            session.save(value);
        } catch (KeyPermanentlyInvalidatedException invalid) {
            store().deleteEntry(ALIAS);
            session.save(value);
        }
    }

    void clear() throws IOException { session.clear(); }
}
