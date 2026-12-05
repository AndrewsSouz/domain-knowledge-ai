package com.domainknowledge.shared.handler;

import com.domainknowledge.chat.exception.UnreadableAnswerException;
import com.domainknowledge.chat.exception.UnreadableRewriteException;
import com.domainknowledge.conversation.exception.ConversationNotFoundException;
import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.storage.exception.StorageException;
import com.domainknowledge.ingestion.exception.EmptyFileException;
import com.domainknowledge.ingestion.exception.DocumentNotFailedException;
import com.domainknowledge.ingestion.exception.DocumentNotOwnedException;
import com.domainknowledge.ingestion.exception.GroupNotAllowedException;
import com.domainknowledge.ingestion.exception.InvalidGroupsException;
import com.domainknowledge.ingestion.exception.UnsupportedDocumentTypeException;
import com.domainknowledge.retrieval.exception.InvalidSearchException;
import java.time.Duration;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Erros da API em Problem Details (RFC 9457): JSON com {@code type},
 * {@code title}, {@code status}, {@code detail} e {@code instance}. A classe
 * mãe já cuida das exceções do Spring MVC (parâmetro inválido, parte do
 * multipart faltando, arquivo grande demais...); aqui entram as do domínio.
 */
@Slf4j
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    /** O mesmo limite que o multipart aplica, pra mensagem não mentir se ele mudar. */
    private final DataSize maxFileSize;

    ApiExceptionHandler(@Value("${spring.servlet.multipart.max-file-size}") DataSize maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    @ExceptionHandler(EmptyFileException.class)
    ProblemDetail emptyFile(EmptyFileException e) {
        return problem(HttpStatus.BAD_REQUEST, "Arquivo vazio", e.getMessage());
    }

    @ExceptionHandler(UnsupportedDocumentTypeException.class)
    ProblemDetail unsupportedType(UnsupportedDocumentTypeException e) {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Tipo de arquivo não aceito", e.getMessage());
    }

    @ExceptionHandler(InvalidGroupsException.class)
    ProblemDetail invalidGroups(InvalidGroupsException e) {
        return problem(HttpStatus.BAD_REQUEST, "Grupos inválidos", e.getMessage());
    }

    /** Spec 004, RF2: só dá acesso a grupo de que participa. */
    @ExceptionHandler(GroupNotAllowedException.class)
    ProblemDetail groupNotAllowed(GroupNotAllowedException e) {
        return problem(HttpStatus.FORBIDDEN, "Grupo não permitido", e.getMessage());
    }

    /** Spec 006, RF6: só o dono reprocessa. */
    @ExceptionHandler(DocumentNotOwnedException.class)
    ProblemDetail notOwned(DocumentNotOwnedException e) {
        return problem(HttpStatus.FORBIDDEN, "Reprocesso não permitido", e.getMessage());
    }

    /** Spec 006, RF6: só documento {@code FAILED} é reprocessado. */
    @ExceptionHandler(DocumentNotFailedException.class)
    ProblemDetail notFailed(DocumentNotFailedException e) {
        return problem(HttpStatus.CONFLICT, "Documento não reprocessável", e.getMessage());
    }

    @ExceptionHandler(DocumentNotFoundException.class)
    ProblemDetail notFound(DocumentNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Documento não encontrado", e.getMessage());
    }

    /** Spec 005, RF7: conversa que não existe ou de outra pessoa, a mesma resposta. */
    @ExceptionHandler(ConversationNotFoundException.class)
    ProblemDetail conversationNotFound(ConversationNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Conversa não encontrada", e.getMessage());
    }

    @ExceptionHandler(StorageException.class)
    ProblemDetail storageFailed(StorageException e) {
        log.warn("Falha no storage", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Storage indisponível",
                "Não foi possível guardar o arquivo agora. Tente de novo em instantes.");
    }

    @ExceptionHandler(InvalidSearchException.class)
    ProblemDetail invalidSearch(InvalidSearchException e) {
        return problem(HttpStatus.BAD_REQUEST, "Busca inválida", e.getMessage());
    }

    /**
     * Provedor de embedding no limite por minuto (spec 002, RF10): a busca não
     * espera, responde {@code 503} com o {@code Retry-After} em segundos.
     */
    @ExceptionHandler(EmbeddingRateLimitedException.class)
    ResponseEntity<ProblemDetail> embeddingRateLimited(EmbeddingRateLimitedException e) {
        long seconds = seconds(e.getRetryAfter());
        return retryLater(seconds, problem(HttpStatus.SERVICE_UNAVAILABLE, "Provedor de embedding no limite",
                "O provedor de embedding está no limite de pedidos por minuto. Tente de novo em %d s."
                        .formatted(seconds)));
    }

    @ExceptionHandler(EmbeddingQuotaExhaustedException.class)
    ProblemDetail embeddingQuotaExhausted(EmbeddingQuotaExhaustedException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Cota do provedor de embedding esgotada",
                "A cota diária do provedor de embedding acabou; a busca volta quando ela renovar.");
    }

    @ExceptionHandler(EmbeddingUnavailableException.class)
    ProblemDetail embeddingUnavailable(EmbeddingUnavailableException e) {
        log.warn("Provedor de embedding indisponível na busca", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Provedor de embedding indisponível",
                "Não foi possível processar a pergunta agora. Tente de novo em instantes.");
    }

    /**
     * LLM no limite por minuto, com espera maior que a que o advisor aceita
     * esperar (spec 003, RF7). É {@code 503}, e não {@code 429}: quem estourou
     * o limite foi a aplicação no provedor, não o cliente da API. O
     * {@code 429} de limite por usuário é do gateway (ADR 0011).
     */
    @ExceptionHandler(ChatRateLimitedException.class)
    ResponseEntity<ProblemDetail> chatRateLimited(ChatRateLimitedException e) {
        long seconds = seconds(e.getRetryAfter());
        return retryLater(seconds, problem(HttpStatus.SERVICE_UNAVAILABLE, "Provedor do LLM no limite",
                "O provedor do LLM está no limite de pedidos por minuto. Tente de novo em %d s."
                        .formatted(seconds)));
    }

    @ExceptionHandler(ChatQuotaExhaustedException.class)
    ProblemDetail chatQuotaExhausted(ChatQuotaExhaustedException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Cota do provedor do LLM esgotada",
                "A cota diária do provedor do LLM acabou; as perguntas voltam quando ela renovar.");
    }

    @ExceptionHandler(ChatUnavailableException.class)
    ProblemDetail chatUnavailable(ChatUnavailableException e) {
        // O motivo já foi pro log na tradução do erro (com o stack trace, se
        // era desconhecido); aqui, uma linha só.
        log.warn("Pergunta respondida com 503: provedor do LLM indisponível");
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Provedor do LLM indisponível",
                "Não foi possível gerar a resposta agora. Tente de novo em instantes.");
    }

    /** O provedor respondeu, mas não no formato pedido: {@code 502}. */
    @ExceptionHandler(UnreadableAnswerException.class)
    ProblemDetail unreadableAnswer(UnreadableAnswerException e) {
        log.warn("Resposta do LLM fora do formato", e);
        return problem(HttpStatus.BAD_GATEWAY, "Resposta do LLM fora do formato",
                "O LLM respondeu fora do formato esperado. Tente de novo.");
    }

    /** Spec 005, decisão 7: a reescrita da pergunta veio vazia ou longa demais, como a resposta fora do formato. */
    @ExceptionHandler(UnreadableRewriteException.class)
    ProblemDetail unreadableRewrite(UnreadableRewriteException e) {
        log.warn("Reescrita da pergunta fora do formato: {}", e.getMessage());
        return problem(HttpStatus.BAD_GATEWAY, "Reescrita da pergunta fora do formato",
                "O LLM não devolveu uma pergunta reescrita que dê pra buscar. Tente de novo.");
    }

    /**
     * Corpo JSON que não passa na Bean Validation ({@code @Valid}): o
     * {@code detail} traz as mensagens dos campos, em vez do genérico do Spring.
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .distinct()
                .sorted()
                .collect(Collectors.joining("; "));
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Pedido inválido", detail);
        return handleExceptionInternal(e, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.CONTENT_TOO_LARGE, "Arquivo grande demais",
                "O arquivo passa do tamanho máximo aceito (%d MB).".formatted(maxFileSize.toMegabytes()));
        return handleExceptionInternal(e, problem, headers, HttpStatus.CONTENT_TOO_LARGE, request);
    }

    /**
     * Qualquer erro não previsto: 500, também em Problem Details, sem expor o
     * detalhe interno. O erro completo vai pro log.
     */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Erro inesperado", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno",
                "Algo deu errado do nosso lado. Tente de novo; se continuar, avise o suporte.");
    }

    /** Segundos inteiros pro {@code Retry-After}, arredondados pra cima, no mínimo 1. */
    private static long seconds(Duration duration) {
        return Math.max(1, Math.ceilDiv(duration.toMillis(), 1000));
    }

    private static ResponseEntity<ProblemDetail> retryLater(long seconds, ProblemDetail problem) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(seconds))
                .body(problem);
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
