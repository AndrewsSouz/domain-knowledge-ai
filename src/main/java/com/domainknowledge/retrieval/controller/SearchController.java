package com.domainknowledge.retrieval.controller;

import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.retrieval.model.SearchResult;
import com.domainknowledge.retrieval.service.RetrievalService;
import com.domainknowledge.shared.config.OpenApiConfiguration;
import com.domainknowledge.shared.model.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Busca semântica nos documentos indexados (spec 002, RF10) que a pessoa lê (spec 004, RF4). */
@Tag(name = OpenApiConfiguration.SEARCH)
@RestController
@RequestMapping("/v1/search")
@RequiredArgsConstructor
class SearchController {

    private final RetrievalService retrieval;

    /** {@code POST} e não {@code GET}: a pergunta vai no corpo, sem limite de URL nem cair em log de acesso. */
    @Operation(summary = "Buscar os trechos mais parecidos com uma pergunta", description = """
            Busca pelo sentido (busca semântica) e devolve os trechos mais próximos, com o documento de \
            origem e o score de 0 a 1. Não gera resposta nem descarta trechos pouco relevantes: serve pra \
            ver o que uma pergunta recuperaria. Só entre os documentos que a pessoa pode ler.""")
    @PostMapping
    SearchResult search(@Valid @RequestBody SearchRequest request, Caller caller) {
        return retrieval.search(request, caller);
    }
}
