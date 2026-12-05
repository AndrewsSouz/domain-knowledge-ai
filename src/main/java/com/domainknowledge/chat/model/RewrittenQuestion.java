package com.domainknowledge.chat.model;

import lombok.Builder;

/**
 * A pergunta de continuação reescrita pra se entender sem a conversa (spec
 * 005, RF3).
 *
 * @param text a pergunta reescrita: é ela que vai pra busca dos trechos
 */
@Builder
public record RewrittenQuestion(String text) {
}
