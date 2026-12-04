package com.domainknowledge.infrastructure.ai.integration;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import java.util.Optional;

/**
 * Traduz o erro de um provedor de LLM numa {@link ChatException} (spec 003,
 * RNF6). Cada provedor avisa "estourou a cota" do seu jeito; a tradução é a
 * única peça escrita por provedor. Provedor sem tradutor próprio cai no
 * {@link GenericChatErrorTranslator}, com menos precisão na espera.
 */
public interface ChatErrorTranslator {

    /** O erro traduzido, ou vazio se o erro não é deste provedor. */
    Optional<ChatException> translate(Throwable error);
}
