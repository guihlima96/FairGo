package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Orçamento de tentativas administrativas por origem (propriedades fairgo.admin.tentativas.*). */
@ConfigurationProperties("fairgo.admin.tentativas")
@Validated
record PoliticaAdminTentativas(@Positive @Max(10_000) int maximo, @Positive @Max(86_400) int segundos) {}
