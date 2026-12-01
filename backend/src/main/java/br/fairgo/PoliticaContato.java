package br.fairgo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("fairgo.contato")
@Validated
record PoliticaContato(@NotNull @Valid Janela emissao, @NotNull @Valid Janela confirmacao) {
    record Janela(@Positive int origem, @Positive int global, @Positive int segundos) {}
}
