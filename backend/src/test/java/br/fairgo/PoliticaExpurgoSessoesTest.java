package br.fairgo;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;

/** Validação das propriedades fairgo.sessao.expurgo.* e métricas agregadas (SEC-002.0.2). */
class PoliticaExpurgoSessoesTest {
    @Configuration
    @EnableConfigurationProperties(PoliticaExpurgoSessoes.class)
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
                "fairgo.sessao.expurgo.habilitado", "true",
                "fairgo.sessao.expurgo.lote", "200",
                "fairgo.sessao.expurgo.intervalo-segundos", "300",
                "fairgo.sessao.expurgo.atraso-inicial-segundos", "60");
    }

    @Test void aceitaConfiguracaoPadraoERejeitaLimitesInvalidos() {
        assertDoesNotThrow(() -> carregar(validas()));
        for (var entrada : Map.of(
                "fairgo.sessao.expurgo.lote", new String[]{"0", "-1", "5001"},
                "fairgo.sessao.expurgo.intervalo-segundos", new String[]{"0", "-1", "86401"},
                "fairgo.sessao.expurgo.atraso-inicial-segundos", new String[]{"-1", "3601"}).entrySet()) {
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

    @Test void metricasRegistramExecucoesEFalhas() {
        var m = new MetricasExpurgoSessoes();
        m.registrarExecucao(12, 500_000L);
        m.registrarFalha(200_000L);
        assertEquals(2, m.getExecucoes());
        assertEquals(1, m.getFalhas());
        assertEquals(12, m.getSessoesRemovidas());
        assertEquals(12, m.getUltimoLoteRemovido());
        assertEquals(700_000L, m.getNanosExecucao());
    }
}
