package com.domainknowledge.evaluation.model;

import lombok.Builder;

/**
 * A configuração da aplicação avaliada, registrada no relatório (spec 007,
 * RF12). Lida do {@code application.yml} e do {@code .env}, os mesmos que a
 * aplicação lê, pra não repetir valores que podem mudar.
 *
 * @param chatProvider        {@code AI_CHAT_PROVIDER}: {@code google-genai},
 *                            {@code openai} (o Groq) ou {@code none} (LLM fake)
 * @param chatModel           o modelo do provedor escolhido; nulo no fake
 * @param embeddingFake       sem {@code GEMINI_API_KEY}: embeddings fake, sem
 *                            sentido semântico
 * @param similarityThreshold limiar de similaridade da recuperação
 * @param topK                trechos buscados por pergunta
 * @param historyWindow       mensagens do histórico na conversa
 */
@Builder(toBuilder = true)
public record RunConfiguration(
        String applicationUrl,
        String userId,
        String groups,
        String chatProvider,
        String chatModel,
        String embeddingModel,
        boolean embeddingFake,
        double similarityThreshold,
        int topK,
        int historyWindow) {

    /** Sem provedor, o LLM é o fake: a execução serve pra testar a avaliação, não mede a qualidade. */
    public boolean chatFake() {
        return chatModel == null;
    }
}
