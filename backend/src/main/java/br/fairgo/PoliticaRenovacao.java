package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Cotas de renovação de sessão rotativa (propriedades fairgo.sessao.renovacao.*). */
@ConfigurationProperties("fairgo.sessao.renovacao")
@Validated
record PoliticaRenovacao(
        @Positive @Max(100_000) int origem,
        @Positive @Max(1_000_000) int global,
        @Positive @Max(86_400) int segundos) {}
