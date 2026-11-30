package com.domainknowledge.shared.util;

/**
 * Estimativa de tokens a partir do tamanho do texto. Token é o pedaço de
 * texto que o modelo conta (parte de uma palavra, uma palavra curta, um
 * sinal). Medido com o próprio Gemini Embedding 2: 4,00 caracteres por token
 * no corpus da demo (plan 002, §15).
 *
 * <p>Estimar evita uma chamada de contagem pra cada trecho; o limite por
 * minuto configurado abaixo do real cobre o erro da estimativa.
 */
public final class TokenEstimator {

    public static final int CHARS_PER_TOKEN = 4;

    private TokenEstimator() {
    }

    /** Tokens estimados de um texto, arredondando pra cima. */
    public static int tokens(String text) {
        return (text.length() + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }

    /** Caracteres que cabem num número de tokens. */
    public static int chars(int tokens) {
        return tokens * CHARS_PER_TOKEN;
    }
}
