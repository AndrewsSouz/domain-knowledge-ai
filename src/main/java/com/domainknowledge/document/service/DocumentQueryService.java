package com.domainknowledge.document.service;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.shared.model.Caller;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Leituras de documento para os outros pacotes; mudanças passam pelo {@link DocumentLifecycle}. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class DocumentQueryService {

    private final DocumentRepository repository;

    /**
     * Sem checar permissão: pro uso interno (indexação, upload). O que chega
     * pela API passa pelo {@link #getReadable}.
     *
     * @throws DocumentNotFoundException se o id não existe
     */
    public Document getById(UUID id) {
        return repository.findById(id).orElseThrow(() -> new DocumentNotFoundException(id));
    }

    /**
     * O documento, se a pessoa lê (spec 004, RF5). O alheio dá a mesma
     * exceção do id que não existe: a resposta não confirma que ele existe.
     *
     * @throws DocumentNotFoundException se o id não existe ou a pessoa não lê
     */
    public Document getReadable(UUID id, Caller caller) {
        return repository.findById(id)
                .filter(document -> document.isReadableBy(caller))
                .orElseThrow(() -> new DocumentNotFoundException(id));
    }

    /**
     * Página dos documentos que a pessoa lê, mais recentes primeiro.
     *
     * @param status {@code null} lista todos
     */
    public Page<Document> list(Caller caller, DocumentStatus status, int page, int size) {
        return repository.findReadable(status == null ? null : status.name(), caller.id(),
                caller.groups().toArray(String[]::new), PageRequest.of(page, size));
    }

    /** O mesmo arquivo do mesmo dono: o duplicado vale por dono (spec 004, RF6). */
    public Optional<Document> findBySha256AndOwner(String sha256, String uploadedBy) {
        return repository.findBySha256AndUploadedBy(sha256, uploadedBy);
    }
}
