package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Cota de uploads manuais por titular Driver (propriedades fairgo.upload.manual.*). */
@ConfigurationProperties("fairgo.upload.manual")
@Validated
record PoliticaUploadManual(@Positive @Max(10_000) int maximo, @Positive @Max(86_400) int segundos) {}
