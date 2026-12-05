package com.domainknowledge.retrieval.controller;

import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.retrieval.model.SearchResult;
import com.domainknowledge.retrieval.service.RetrievalService;
import com.domainknowledge.shared.model.Caller;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Busca semântica nos documentos indexados (spec 002, RF10) que a pessoa lê (spec 004, RF4). */
@RestController
@RequestMapping("/v1/search")
@RequiredArgsConstructor
class SearchController {

    private final RetrievalService retrieval;

    /** {@code POST} e não {@code GET}: a pergunta vai no corpo, sem limite de URL nem cair em log de acesso. */
    @PostMapping
    SearchResult search(@Valid @RequestBody SearchRequest request, Caller caller) {
        return retrieval.search(request, caller);
    }
}
