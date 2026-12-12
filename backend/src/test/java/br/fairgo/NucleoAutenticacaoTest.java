package br.fairgo;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import br.fairgo.seguranca.ConfiguracaoSenhas;
import br.fairgo.seguranca.VerificadorCredencial;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class NucleoAutenticacaoTest {

    @Test void verificadorCredencialUsaHashFicticioQuandoAusente() {
        var verificacoes = new AtomicInteger();
        var encoder = new PasswordEncoder() {
            @Override public String encode(CharSequence raw) { return "hash-ficticio"; }
            @Override public boolean matches(CharSequence raw, String encoded) {
                verificacoes.incrementAndGet();
                return "hash-valido".equals(encoded) && "segredo123".contentEquals(raw);
            }
        };
        var verificador = new VerificadorCredencial(encoder);

        assertFalse(verificador.conferir("segredo123", null));
        assertEquals(1, verificacoes.get());
        assertFalse(verificador.conferir("errada", "hash-valido"));
        assertTrue(verificador.conferir("segredo123", "hash-valido"));
    }

    @Test void extrairCabecalhoRejeitaAusenteInvalidoOuDuplicado() {
        String drv = "drv_" + "a".repeat(64);
        String rfr = "rfr_" + "b".repeat(64);
        String adm = "c".repeat(64);

        assertEquals(drv, CabecalhoAutorizacao.extrair(reqAuth(List.of("Bearer " + drv)), "Bearer", "drv_[0-9a-f]{64}"));
        assertEquals(rfr, CabecalhoAutorizacao.extrair(reqAuth(List.of("Refresh " + rfr)), "Refresh", "rfr_[0-9a-f]{64}"));
        assertEquals(adm, CabecalhoAutorizacao.extrair(reqAuth(List.of("Bearer " + adm)), "Bearer", "[0-9a-f]{64}"));

        assertNull(CabecalhoAutorizacao.extrair(reqAuth(List.of()), "Bearer", "drv_[0-9a-f]{64}"));
        assertNull(CabecalhoAutorizacao.extrair(reqAuth(List.of("Refresh " + drv)), "Bearer", "drv_[0-9a-f]{64}"));
        assertNull(CabecalhoAutorizacao.extrair(reqAuth(List.of("Bearer " + rfr)), "Bearer", "drv_[0-9a-f]{64}"));
        assertNull(CabecalhoAutorizacao.extrair(reqAuth(List.of("Bearer " + drv, "Bearer " + drv)), "Bearer", "drv_[0-9a-f]{64}"));
    }

    @Test void configuracaoSenhasFuncionaSemAmbienteServletParaCliAdmin() {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(ConfiguracaoSenhas.class, VerificadorCredencial.class);
            ctx.refresh();
            var encoder = ctx.getBean(PasswordEncoder.class);
            var verificador = ctx.getBean(VerificadorCredencial.class);
            String hash = encoder.encode("SenhaForte123");
            assertTrue(verificador.conferir("SenhaForte123", hash));
            assertFalse(verificador.conferir("SenhaErrada123", hash));
        }
    }

    @Test void autenticacaoDriverValidaParametrosSemServlet() {
        var sessoes = new SessoesDriver(null, null, null, 0, 0);
        var encoder = new PasswordEncoder() {
            @Override public String encode(CharSequence raw) { return "ficticio"; }
            @Override public boolean matches(CharSequence raw, String encoded) { return false; }
        };
        var auth = new AutenticacaoDriver(null, null, new VerificadorCredencial(encoder), null, sessoes);

        var ex503 = assertThrows(ResponseStatusException.class,
                () -> auth.autenticar("driver@example.invalid", "12345678", "127.0.0.1", true));
        assertEquals(503, ex503.getStatusCode().value());

        var ex401Token = assertThrows(ResponseStatusException.class,
                () -> auth.encerrarSessao(null, () -> UUID.randomUUID().toString()));
        assertEquals(401, ex401Token.getStatusCode().value());

        var ex401Principal = assertThrows(ResponseStatusException.class,
                () -> auth.encerrarSessao("drv_" + "a".repeat(64), () -> "nao-uuid"));
        assertEquals(401, ex401Principal.getStatusCode().value());
    }

    private static HttpServletRequest reqAuth(List<String> valores) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                NucleoAutenticacaoTest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class },
                (proxy, method, args) -> "getHeaders".equals(method.getName()) && args != null
                        && "Authorization".equals(args[0])
                        ? Collections.enumeration(valores)
                        : null);
    }
}
