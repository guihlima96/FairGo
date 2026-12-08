package br.fairgo;

import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-002.0.1 — validação de prazos técnicos e cabeçalhos HTTP sem banco (AUD71-03, AUD71-07). */
class SessoesDriverPoliticaTest {
    @Test void validaLimitesMinimosEMaximosDosPrazos() {
        assertDoesNotThrow(() -> new SessoesDriver(null, null, null, 0, 0));
        assertDoesNotThrow(() -> new SessoesDriver(null, null, null, 60, 1));
        assertDoesNotThrow(() -> new SessoesDriver(null, null, null, 900, 30));
        assertDoesNotThrow(() -> new SessoesDriver(null, null, null, 86_400, 365));

        for (int[] caso : new int[][]{
                {-1, 30}, {900, -1}, {900, 0}, {0, 30},
                {59, 1}, {86_401, 2}, {900, 366}, {86_400, 0}, {3600, 1} // (3600,1) é válido; testar 86_400*2 vs 1 abaixo
        }) {
            if (caso[0] == 3600 && caso[1] == 1) continue;
            assertThrows(IllegalArgumentException.class,
                    () -> new SessoesDriver(null, null, null, caso[0], caso[1]),
                    caso[0] + "," + caso[1]);
        }
        assertThrows(IllegalArgumentException.class, () -> new SessoesDriver(null, null, null, 86_401, 1));
    }

    @Test void rejeitaCabecalhoInvalidoOuDuplicadoESemFallbackQuandoDesativado() {
        var encoderSemUso = new PasswordEncoder() {
            public String encode(CharSequence raw) { return "ficticio"; }
            public boolean matches(CharSequence raw, String encoded) { throw new AssertionError("Não deve verificar"); }
        };
        var sessoesDesativadas = new SessoesDriver(null, null, null, 0, 0);
        var contas = new ContaDriver(null, null, encoderSemUso, null, null, null, sessoesDesativadas);

        for (List<String> modos : List.of(List.of(""), List.of("legada"), List.of("ROTATIVA"),
                List.of("rotativa", "rotativa"))) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> contas.entrar(new ContaDriver.Login("a@b.c", "12345678"), req(modos)));
            assertEquals(400, ex.getStatusCode().value());
        }

        var ex503 = assertThrows(ResponseStatusException.class,
                () -> contas.entrar(new ContaDriver.Login("a@b.c", "12345678"), req(List.of("rotativa"))));
        assertEquals(503, ex503.getStatusCode().value());
    }

    private static HttpServletRequest req(List<String> modos) {
        return (HttpServletRequest) Proxy.newProxyInstance(SessoesDriverPoliticaTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getHeaders" -> "FairGo-Sessao".equals(a[0])
                            ? Collections.enumeration(modos)
                            : Collections.emptyEnumeration();
                    default -> null;
                });
    }
}
