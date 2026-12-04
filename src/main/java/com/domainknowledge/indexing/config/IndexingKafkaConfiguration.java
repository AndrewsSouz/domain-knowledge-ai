package com.domainknowledge.indexing.config;

import com.domainknowledge.document.exception.DocumentNotFoundException;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.exception.ChecksumMismatchException;
import com.domainknowledge.indexing.exception.NoExtractableTextException;
import com.domainknowledge.indexing.exception.TextExtractionException;
import com.domainknowledge.indexing.messaging.MarkFailedRecoverer;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingException;
import com.domainknowledge.infrastructure.storage.exception.StorageObjectNotFoundException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration(proxyBeanMethods = false)
class IndexingKafkaConfiguration {

    /**
     * Tratamento de erro do consumidor (spec 001, RF7; plan 001 §7). O Boot liga este bean
     * no container do {@code @KafkaListener}.
     *
     * <ul>
     *   <li>Erro inesperado (storage fora do ar, banco lento): 3 novas
     *       tentativas, esperando 1 s, 2 s e 4 s. Depois, {@code FAILED}.</li>
     *   <li>Erro que não muda tentando de novo (arquivo sumiu, hash diferente,
     *       documento não existe, arquivo sem texto ou ilegível): {@code FAILED}
     *       na hora.</li>
     *   <li>Erro do provedor de embedding ({@link EmbeddingException} e
     *       filhas): {@code FAILED} na hora. O {@code EmbeddingService} já
     *       esperou e repetiu o que valia a pena; repetir o documento inteiro
     *       gastaria a cota de novo em todos os lotes (plan 002 §6.4).</li>
     *   <li>Desligamento no meio de uma espera
     *       ({@code EmbeddingInterruptedException}): fica como erro comum, de
     *       propósito. O container já está parando, o back-off sai na hora sem
     *       confirmar o offset, e a mensagem volta na próxima subida, com o
     *       documento ainda em {@code PROCESSING}. Se mesmo assim chegar ao
     *       recoverer, ele não marca {@code FAILED}.</li>
     * </ul>
     *
     * A espera acontece na thread do consumidor daquela partição: as mensagens
     * de trás esperam, e a ordem por documento se mantém.
     */
    @Bean
    DefaultErrorHandler indexingErrorHandler(DocumentLifecycle lifecycle) {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(3);
        backOff.setInitialInterval(1_000);
        backOff.setMultiplier(2.0);
        DefaultErrorHandler handler = new DefaultErrorHandler(new MarkFailedRecoverer(lifecycle), backOff);
        handler.addNotRetryableExceptions(
                StorageObjectNotFoundException.class,
                ChecksumMismatchException.class,
                DocumentNotFoundException.class,
                TextExtractionException.class,
                NoExtractableTextException.class,
                EmbeddingException.class);
        // Confirma o offset da mensagem recuperada na hora, sem esperar a próxima.
        handler.setCommitRecovered(true);
        return handler;
    }
}
