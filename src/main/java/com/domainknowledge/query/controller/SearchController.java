package com.domainknowledge.query.controller;

import com.domainknowledge.query.model.SearchRequest;
import com.domainknowledge.query.model.SearchResult;
import com.domainknowledge.query.service.SemanticSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Busca semântica nos documentos indexados (spec 002, RF10). */
@RestController
@RequestMapping("/v1/search")
@RequiredArgsConstructor
class SearchController {

    private final SemanticSearchService search;

    /** {@code POST} e não {@code GET}: a pergunta vai no corpo, sem limite de URL nem cair em log de acesso. */
    @PostMapping
    SearchResult search(@Valid @RequestBody SearchRequest request) {
        return search.search(request);
    }
}
