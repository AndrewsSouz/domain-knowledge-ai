package com.domainknowledge.shared.model;

import java.util.Set;
import lombok.Builder;

/**
 * Quem está chamando a API, como o gateway informou (ADR 0011). O controller
 * recebe pronto, como parâmetro, e passa adiante: os serviços não leem a
 * identidade escondida em contexto nenhum.
 *
 * @param id     o identificador da pessoa ({@code X-User-Id})
 * @param groups os grupos dela, normalizados ({@code X-User-Groups}); vazio
 *               (ou nulo) se ela não está em grupo nenhum
 */
@Builder
public record Caller(String id, Set<String> groups) {

    public Caller {
        groups = groups == null ? Set.of() : Set.copyOf(groups);
    }
}
