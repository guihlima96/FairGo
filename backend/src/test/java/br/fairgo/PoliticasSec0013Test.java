package br.fairgo;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;

/** Valida na inicialização do Spring as configurações de SEC-001.3. */
class PoliticasSec0013Test {
    @Configuration
    @EnableConfigurationProperties({PoliticaUploadManual.class, PoliticaSessao.class, PoliticaAdminTentativas.class})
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
                "fairgo.upload.manual.maximo", "20",
                "fairgo.upload.manual.segundos", "900",
                "fairgo.sessao.maximo", "3",
                "fairgo.admin.tentativas.maximo", "20",
                "fairgo.admin.tentativas.segundos", "300");
    }

    @Test void inicializacaoAceitaPadroesValidos() {
        assertDoesNotThrow(() -> carregar(validas()));
    }

    @Test void inicializacaoRejeitaValoresInvalidos() {
        for (String chave : validas().keySet()) {
            for (String invalido : new String[]{"0", "-1", "99999"}) {
                var mapa = new java.util.HashMap<>(validas());
                mapa.put(chave, invalido);
                Throwable causa = assertThrows(BeansException.class, () -> carregar(mapa), chave + "=" + invalido);
                while (causa != null && !(causa instanceof BindValidationException)) causa = causa.getCause();
                assertNotNull(causa, chave + "=" + invalido);
            }
        }
    }
}
