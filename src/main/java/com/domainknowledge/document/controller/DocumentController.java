package com.domainknowledge.document.controller;

import com.domainknowledge.document.model.DocumentResponse;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.service.DocumentQueryService;
import com.domainknowledge.shared.config.OpenApiConfiguration;
import com.domainknowledge.shared.model.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Leitura de documentos (spec 001, RF3 e RF4), só dos que a pessoa lê (spec
 * 004, RF5). O {@code POST} do mesmo caminho fica no
 * {@code DocumentUploadController}, do domínio de ingestão.
 */
@Tag(name = OpenApiConfiguration.DOCUMENTS)
@RestController
@RequestMapping("/v1/documents")
@RequiredArgsConstructor
class DocumentController {

    private final DocumentQueryService documents;

    /** Documento que a pessoa não lê dá {@code 404}, como o que não existe (spec 004, RF5). */
    @Operation(summary = "Consultar um documento e o status da indexação", description = """
            RECEIVED (recebido), QUEUED (na fila), PROCESSING (indexando), INDEXED (pronto pra perguntas) \
            ou FAILED (falhou, com o motivo). Um documento que a pessoa não pode ler responde 404, como um \
            id que não existe.""")
    @GetMapping("/{id}")
    DocumentResponse get(@PathVariable UUID id, Caller caller) {
        return DocumentResponse.from(documents.getReadable(id, caller));
    }

    /**
     * Página de documentos, mais recentes primeiro. O {@link PagedModel} é o
     * formato estável de página do Spring Data: {@code content} + {@code page}.
     * Só os documentos que a pessoa lê (spec 004, RF5).
     */
    @Operation(summary = "Listar os documentos", description = """
            Os documentos que a pessoa pode ler, do mais recente ao mais antigo, com filtro opcional por \
            status.""")
    @GetMapping
    PagedModel<DocumentResponse> list(
            @RequestParam(required = false) DocumentStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            Caller caller) {
        return new PagedModel<>(documents.list(caller, status, page, size).map(DocumentResponse::from));
    }
}
