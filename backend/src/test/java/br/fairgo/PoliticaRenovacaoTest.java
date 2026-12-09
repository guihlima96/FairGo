package br.fairgo;

import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** Validação das propriedades fairgo.sessao.renovacao.* e proteção da cota global (AUD71-04). */
class PoliticaRenovacaoTest {
    @Configuration
    @EnableConfigurationProperties(PoliticaRenovacao.class)
    static class Config {}

    private static void carregar(Map<String, Object> props) {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("teste", props));
            ctx.register(Config.class);
            ctx.refresh();
        }
    }

    private static Map<String, Object> validas() {
        return Map.of(
                "fairgo.sessao.renovacao.origem", "120",
                "fairgo.sessao.renovacao.global", "6000",
                "fairgo.sessao.renovacao.segundos", "900");
    }

    @Test void inicializacaoAceitaPadroesERejeitaLimitesInvalidos() {
        assertDoesNotThrow(() -> carregar(validas()));
        for (var entrada : Map.of(
                "fairgo.sessao.renovacao.origem", new String[]{"0", "-1", "100001"},
                "fairgo.sessao.renovacao.global", new String[]{"0", "-1", "1000001"},
                "fairgo.sessao.renovacao.segundos", new String[]{"0", "-1", "86401"}).entrySet()) {
            for (String invalido : entrada.getValue()) {
                var mapa = new HashMap<>(validas());
                mapa.put(entrada.getKey(), invalido);
                Throwable causa = assertThrows(BeansException.class, () -> carregar(mapa),
                        entrada.getKey() + "=" + invalido);
                while (causa != null && !(causa instanceof BindValidationException)) causa = causa.getCause();
                assertNotNull(causa, entrada.getKey() + "=" + invalido);
            }
        }
    }

    @Test void protocoloDesativadoECabecalhosInvalidosNaoConsomemCotaGlobal() {
        var chamadas = new ArrayList<String>();
        var tentativas = new TentativasDriver(null, null, new PoliticaRenovacao(120, 6000, 900), null) {
            @Override void limitarRenovacaoOrigem(String origem) { chamadas.add("origem:" + origem); }
            @Override void limitarRenovacaoGlobal() { chamadas.add("global"); }
        };

        var desativado = new RenovacaoSessaoDriver(new SessoesDriver(null, null, null, 0, 0), tentativas);
        var ex503 = assertThrows(ResponseStatusException.class, () -> desativado.renovar(req(List.of())));
        assertEquals(503, ex503.getStatusCode().value());
        assertTrue(chamadas.isEmpty());

        var ativo = new RenovacaoSessaoDriver(new SessoesDriver(null, null, null, 900, 30), tentativas);
        String valido = "Refresh rfr_" + "a".repeat(64);
        for (List<String> auths : List.of(List.<String>of(), List.of("Bearer drv_" + "a".repeat(64)),
                List.of("Refresh rfr_curto"), List.of(valido, valido))) {
            chamadas.clear();
            var ex401 = assertThrows(ResponseStatusException.class, () -> ativo.renovar(req(auths)));
            assertEquals(401, ex401.getStatusCode().value());
            assertEquals(List.of("origem:127.0.0.1"), chamadas);
        }
    }

    private static HttpServletRequest req(List<String> auths) {
        return (HttpServletRequest) Proxy.newProxyInstance(PoliticaRenovacaoTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getHeaders" -> "Authorization".equals(a[0])
                            ? Collections.enumeration(auths)
                            : Collections.emptyEnumeration();
                    default -> null;
                });
    }
}
