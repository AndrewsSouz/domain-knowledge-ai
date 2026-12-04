package com.domainknowledge.infrastructure.ai.integration;

import com.google.genai.errors.ApiException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.core.io.ClassPathResource;

/**
 * Exceções do SDK do Google montadas pelo próprio SDK, a partir de corpos de
 * erro reais do Gemini ({@code src/test/resources/gemini/}). O teste usa a
 * mensagem como o SDK formata de verdade, não uma imitação; se o SDK mudar
 * o formato num upgrade, o teste quebra.
 */
final class GeminiSdkErrors {

    private GeminiSdkErrors() {
    }

    /** Como o {@code GoogleGenAiChatModel} entrega: a exceção do SDK embrulhada. */
    static RuntimeException fromFixture(int code, String reason, String fixture) {
        return fromBody(code, reason, read(fixture));
    }

    static RuntimeException fromBody(int code, String reason, String body) {
        Response response = new Response.Builder()
                .request(new Request.Builder().url("https://generativelanguage.googleapis.com/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(reason)
                .body(ResponseBody.create(body, MediaType.get("application/json")))
                .build();
        try {
            ApiException.throwFromResponse(response);
        } catch (ApiException e) {
            return new RuntimeException("Failed to generate content", e);
        }
        throw new AssertionError("O SDK não lançou exceção pra " + code);
    }

    private static String read(String fixture) {
        try {
            return new ClassPathResource("gemini/" + fixture).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
