package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Parâmetros do expurgo periódico de sessões administrativas expiradas. */
@ConfigurationProperties("fairgo.admin.sessao.expurgo")
@Validated
record PoliticaExpurgoSessoesAdmin(
        boolean habilitado,
        @Positive @Max(10_000) int lote,
        @Positive @Max(86_400) int intervaloSegundos,
        @Positive @Max(86_400) int atrasoInicialSegundos) {}
