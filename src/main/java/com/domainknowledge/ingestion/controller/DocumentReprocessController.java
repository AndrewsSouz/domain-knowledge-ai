package com.domainknowledge.ingestion.controller;

import com.domainknowledge.document.model.DocumentResponse;
import com.domainknowledge.ingestion.service.DocumentReprocessService;
import com.domainknowledge.shared.model.Caller;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * {@code POST /v1/documents/{id}/reprocess} (spec 006, RF5): o dono põe um
 * documento {@code FAILED} na fila de novo, sem reenviar o arquivo. Fica na
 * ingestão, ao lado do upload, porque publica o evento.
 */
@RestController
@RequestMapping("/v1/documents")
@RequiredArgsConstructor
class DocumentReprocessController {

    private final DocumentReprocessService reprocessService;

    @PostMapping("/{id}/reprocess")
    ResponseEntity<DocumentResponse> reprocess(@PathVariable UUID id, Caller caller) {
        DocumentResponse body = DocumentResponse.from(reprocessService.reprocess(id, caller));
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/v1/documents/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return ResponseEntity.accepted().location(location).body(body);
    }
}
