package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Configuração do expurgo periódico de sessões Driver (fairgo.sessao.expurgo.*). */
@ConfigurationProperties("fairgo.sessao.expurgo")
@Validated
record PoliticaExpurgoSessoes(
        boolean habilitado,
        @Positive @Max(5_000) int lote,
        @Positive @Max(86_400) int intervaloSegundos,
        @PositiveOrZero @Max(3_600) int atrasoInicialSegundos) {}
