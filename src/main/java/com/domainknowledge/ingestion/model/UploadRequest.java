package com.domainknowledge.ingestion.model;

import com.domainknowledge.shared.model.Caller;
import java.util.List;
import lombok.Builder;
import org.springframework.core.io.InputStreamSource;

/**
 * Um arquivo recebido no upload, sem depender da camada web.
 *
 * @param title   opcional; sem título, vale o nome do arquivo
 * @param caller  quem está enviando: vira o dono (spec 004, RF2)
 * @param groups  grupos que podem ler, como vieram no pedido; vazio (ou
 *                nulo), só o dono lê
 * @param content abre um stream novo a cada leitura (o {@code MultipartFile}
 *                implementa {@link InputStreamSource}), porque o conteúdo é
 *                lido três vezes: detectar o tipo, calcular o hash e gravar
 */
@Builder
public record UploadRequest(String originalFilename, String title, long sizeBytes, InputStreamSource content,
        Caller caller, List<String> groups) {

    public UploadRequest {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}
