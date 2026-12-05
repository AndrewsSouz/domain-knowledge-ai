package com.domainknowledge.conversation.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Conversas ({@code conversation.*}, spec 005).
 *
 * @param historyWindow quantas das últimas mensagens vão pro LLM, na
 *                      reescrita da pergunta e na resposta (RF5). Pergunta e
 *                      resposta contam uma cada: 10 são 5 pares
 * @param expireAfter   conversa sem pergunta nova por esse prazo é apagada
 *                      pelo MongoDB (RF9); pelo menos uma hora
 */
@Builder
@Validated
@ConfigurationProperties("conversation")
public record ConversationProperties(
        @Min(2) @Max(50) int historyWindow,
        @NotNull Duration expireAfter) {

    public ConversationProperties {
        if (expireAfter != null && expireAfter.compareTo(Duration.ofHours(1)) < 0) {
            throw new IllegalArgumentException("conversation.expire-after precisa ser de pelo menos 1 hora");
        }
    }
}
