package br.fairgo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Quantidade máxima de sessões Driver vigentes por motorista (propriedade fairgo.sessao.maximo). */
@ConfigurationProperties("fairgo.sessao")
@Validated
record PoliticaSessao(@Positive @Max(100) int maximo) {}
