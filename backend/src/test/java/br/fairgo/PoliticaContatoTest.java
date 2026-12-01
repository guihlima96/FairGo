package br.fairgo;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;

class PoliticaContatoTest {
    @Configuration
    @EnableConfigurationProperties(PoliticaContato.class)
    static class Config {}

    @Test void inicializacaoRejeitaCotasNaoPositivas() {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("teste",Map.of(
                    "fairgo.contato.emissao.origem","0","fairgo.contato.emissao.global","1",
                    "fairgo.contato.emissao.segundos","60","fairgo.contato.confirmacao.origem","1",
                    "fairgo.contato.confirmacao.global","1","fairgo.contato.confirmacao.segundos","-1")));
            ctx.register(Config.class);
            Throwable causa = assertThrows(org.springframework.beans.BeansException.class,ctx::refresh);
            while (causa != null && !(causa instanceof BindValidationException)) causa = causa.getCause();
            assertNotNull(causa);
        }
    }
}
