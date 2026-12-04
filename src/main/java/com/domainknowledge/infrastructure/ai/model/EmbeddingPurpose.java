package com.domainknowledge.infrastructure.ai.model;

/**
 * Pra que serve o texto enviado ao provedor (spec 002, RF4). O modelo gera
 * vetores melhores sabendo se o texto é um trecho que vai ser achado ou a
 * pergunta que procura por ele.
 */
public enum EmbeddingPurpose {

    /** Trecho de documento, gravado no banco pra ser achado na busca. */
    DOCUMENT,

    /** Pergunta de quem busca, comparada com os trechos. */
    QUERY
}
