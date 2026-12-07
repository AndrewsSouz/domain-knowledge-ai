package com.domainknowledge.ingestion.controller;

import com.domainknowledge.document.model.DocumentResponse;
import com.domainknowledge.ingestion.service.DocumentReprocessService;
import com.domainknowledge.shared.config.OpenApiConfiguration;
import com.domainknowledge.shared.model.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = OpenApiConfiguration.DOCUMENTS)
@RestController
@RequestMapping("/v1/documents")
@RequiredArgsConstructor
class DocumentReprocessController {

    private final DocumentReprocessService reprocessService;

    @Operation(summary = "Tentar de novo a indexação de um documento que falhou", description = """
            Pra um documento com status FAILED, por exemplo quando a cota do provedor de embedding acabou. \
            Usa o arquivo que já está guardado, sem precisar enviar de novo. Só quem enviou o documento pode \
            pedir.""")
    @ApiResponse(responseCode = "202", useReturnTypeSchema = true,
            description = "Documento de volta na fila de indexação")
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
