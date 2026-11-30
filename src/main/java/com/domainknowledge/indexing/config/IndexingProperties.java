package com.domainknowledge.indexing.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Como o texto de um documento é extraído e dividido ({@code indexing.*}).
 *
 * @param chunk      tamanho dos trechos
 * @param extraction limites da extração de texto
 */
@Builder
@Validated
@ConfigurationProperties("indexing")
public record IndexingProperties(
        @Valid @NotNull Chunk chunk,
        @Valid @NotNull Extraction extraction) {

    /**
     * Trecho (<i>chunk</i>): pedaço do texto do tamanho de alguns parágrafos.
     * A busca devolve trechos, não documentos inteiros.
     *
     * @param targetTokens  tamanho alvo de um trecho
     * @param overlapTokens quanto do fim de um trecho se repete no começo do
     *                      seguinte (sobreposição), pra uma ideia cortada no
     *                      meio não se perder
     */
    @Builder
    public record Chunk(@Positive int targetTokens, @Min(0) int overlapTokens) {
    }

    /** @param maxChars texto máximo extraído de um documento (proteção contra arquivo que expande demais) */
    @Builder
    public record Extraction(@Positive int maxChars) {
    }
}
