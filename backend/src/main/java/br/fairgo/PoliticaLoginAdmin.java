package br.fairgo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Limites de tentativas do login administrativo (propriedades fairgo.admin.login.*). */
@ConfigurationProperties("fairgo.admin.login")
@Validated
record PoliticaLoginAdmin(
        @NotNull @Valid Cota origem,
        @NotNull @Valid Cota par,
        @NotNull @Valid Cota conta,
        @NotNull @Valid Cota global) {
    record Cota(@Positive @Max(100_000) int maximo, @Positive @Max(86_400) int segundos) {}
}
