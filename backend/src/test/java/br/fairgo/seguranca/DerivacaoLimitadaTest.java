package br.fairgo.seguranca;

import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;

class DerivacaoLimitadaTest {
    @Test void compartilhaVagasERecuperaAposFalha() throws Exception {
        var ocupadas = new CountDownLatch(2);
        var liberar = new CountDownLatch(1);
        var delegado = new PasswordEncoder() {
            public String encode(CharSequence valor) {
                ocupadas.countDown();
                try {
                    assertTrue(liberar.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) { throw new AssertionError(e); }
                if (valor.length() == 0) throw new IllegalStateException();
                return "fixture";
            }
            public boolean matches(CharSequence valor, String hash) { return false; }
        };
        assertThrows(IllegalArgumentException.class, () -> new DerivacaoLimitada(delegado,0));
        var limitado = new DerivacaoLimitada(delegado,2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var sucesso = pool.submit(() -> limitado.encode("teste"));
            var falha = pool.submit(() -> assertThrows(IllegalStateException.class, () -> limitado.encode("")));
            assertTrue(ocupadas.await(10,TimeUnit.SECONDS));
            assertThrows(DerivacaoLimitada.Saturada.class, () -> limitado.matches("teste","fixture"));
            assertThrows(DerivacaoLimitada.Saturada.class, () -> limitado.encode("teste"));
            liberar.countDown();
            assertEquals("fixture",sucesso.get(10,TimeUnit.SECONDS));
            falha.get(10,TimeUnit.SECONDS);
            assertFalse(limitado.matches("teste","fixture"));
        } finally { liberar.countDown(); pool.shutdownNow(); }
    }
}
