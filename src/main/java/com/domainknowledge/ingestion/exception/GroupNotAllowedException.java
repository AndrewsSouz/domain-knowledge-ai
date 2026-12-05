package com.domainknowledge.ingestion.exception;

import java.util.SortedSet;

/**
 * Upload dando acesso a grupo de que a pessoa não participa (spec 004, RF2,
 * {@code 403}). Sem essa regra, qualquer um poria um documento na base de
 * conhecimento de um grupo alheio, e as respostas desse grupo passariam a
 * citar o que essa pessoa escreveu.
 */
public class GroupNotAllowedException extends RuntimeException {

    public GroupNotAllowedException(SortedSet<String> groups) {
        super("Você não participa do%s %s".formatted(groups.size() > 1 ? "s grupos" : " grupo",
                String.join(", ", groups)));
    }
}
