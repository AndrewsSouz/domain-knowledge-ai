package com.domainknowledge.indexing.exception;

/**
 * O arquivo abriu, mas não tem texto: PDF escaneado (só imagem) ou em branco.
 * Não adianta tentar de novo; OCR está fora do escopo (spec 002, RF2).
 */
public class NoExtractableTextException extends RuntimeException {

    public NoExtractableTextException() {
        super("O documento não tem texto extraível; PDF escaneado precisaria de OCR, que não é suportado");
    }
}
