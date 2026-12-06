package com.domainknowledge.evaluation.model;

import java.util.List;
import lombok.Builder;

/**
 * Um trecho devolvido pela aplicação, resumido pro relatório: de onde veio, o
 * score e as regras que ele define, sem o texto.
 *
 * @param score similaridade de cosseno com a pergunta (a buscada, na
 *              continuação)
 * @param rules as regras que começam um parágrafo do trecho
 */
@Builder
public record ReturnedSource(String documentTitle, int chunkIndex, double score, List<String> rules) {

    public ReturnedSource {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }
}
