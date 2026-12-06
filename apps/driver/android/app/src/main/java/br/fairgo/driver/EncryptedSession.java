package br.fairgo.driver;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Compatible with the original 12-byte IV followed by ciphertext and a 128-bit tag. */
final class EncryptedSession {
    interface Storage {
        byte[] read() throws IOException;
        void write(byte[] value) throws IOException;
        void clear() throws IOException;
    }

    interface Keys {
        SecretKey get(boolean writing) throws Exception;
    }

    private static final int IV = 12;
    private static final int TAG = 16;
    private final Storage storage;
    private final Keys keys;

    EncryptedSession(Storage storage, Keys keys) {
        this.storage = storage;
        this.keys = keys;
    }

    void save(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, keys.get(true));
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv.length != IV) throw new IOException();
        storage.write(ByteBuffer.allocate(IV + encrypted.length).put(iv).put(encrypted).array());
    }

    String read() throws Exception {
        byte[] value = storage.read();
        if (value == null) return null;
        if (value.length > IV + TAG) {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keys.get(false), new GCMParameterSpec(TAG * 8, value, 0, IV));
            try {
                byte[] plain = cipher.doFinal(value, IV, value.length - IV);
                return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plain)).toString();
            } catch (AEADBadTagException | CharacterCodingException invalid) {
                // Authenticated session data must have a valid tag and UTF-8 payload.
            }
        }
        clear();
        return null;
    }

    void clear() throws IOException { storage.clear(); }
}
