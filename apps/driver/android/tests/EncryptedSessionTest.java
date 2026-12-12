package br.fairgo.driver;

import java.io.IOException;
import java.security.KeyStoreException;
import java.util.Arrays;
import javax.crypto.KeyGenerator;

public final class EncryptedSessionTest {
    static final class Memory implements EncryptedSession.Storage {
        byte[] bytes;
        boolean unavailable;
        int clears;

        public byte[] read() throws IOException {
            if (unavailable) throw new IOException();
            return bytes;
        }

        public void write(byte[] value) { bytes = value; }

        public void clear() {
            clears++;
            bytes = null;
        }
    }

    static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        var memory = new Memory();
        var key = KeyGenerator.getInstance("AES").generateKey();
        var session = new EncryptedSession(memory, writing -> key);
        check(session.read() == null && memory.clears == 0);
        session.save("synthetic");
        check("synthetic".equals(session.read()));
        byte[] original = memory.bytes.clone();
        memory.unavailable = true;
        try {
            session.read();
            throw new AssertionError();
        } catch (IOException expected) {}
        memory.unavailable = false;
        var unavailableKey = new EncryptedSession(memory, writing -> { throw new KeyStoreException(); });
        try {
            unavailableKey.read();
            throw new AssertionError();
        } catch (KeyStoreException expected) {}
        check(memory.clears == 0 && "synthetic".equals(session.read()));
        for (int length : new int[]{0, 11, 28, original.length - 1}) {
            memory.bytes = Arrays.copyOf(original, length);
            check(session.read() == null && memory.bytes == null);
        }
        memory.bytes = original.clone();
        memory.bytes[12] ^= 1;
        check(session.read() == null && memory.bytes == null);
        session.save("new synthetic session");
        check("new synthetic session".equals(session.read()));
        String rotatingPayload = "{\"origin\":\"https://example.invalid/api/driver/\","
                + "\"token\":\"drv_0123\",\"expiraEm\":\"2026-12-10T18:00:00Z\","
                + "\"renovacao\":\"rfr_4567\",\"renovacaoExpiraEm\":\"2026-12-17T18:00:00Z\","
                + "\"renovacaoPendente\":true}";
        session.save(rotatingPayload);
        check(rotatingPayload.equals(session.read()));
        session.clear();
        check(session.read() == null && memory.clears == 6);
        System.out.println("EncryptedSessionTest passed");
    }
}
