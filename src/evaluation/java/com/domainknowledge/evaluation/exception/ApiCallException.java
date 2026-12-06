package com.domainknowledge.evaluation.exception;

import lombok.Getter;

/**
 * A API não respondeu o que a avaliação pediu: erro HTTP que não é espera
 * ({@code 503} sem {@code Retry-After}, {@code 502}, {@code 4xx}), as
 * tentativas acabaram ou a aplicação está fora do ar.
 */
@Getter
public class ApiCallException extends RuntimeException {

    /** O status HTTP; 0 quando não houve resposta. */
    private final int status;

    public ApiCallException(int status, String message) {
        super(message);
        this.status = status;
    }

    public ApiCallException(String message, Throwable cause) {
        super(message, cause);
        this.status = 0;
    }
}
