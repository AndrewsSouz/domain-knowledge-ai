package com.domainknowledge.retrieval.service;

import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.retrieval.config.RetrievalProperties;
import com.domainknowledge.retrieval.exception.InvalidSearchException;
import com.domainknowledge.retrieval.model.RelevantChunks;
import com.domainknowledge.retrieval.model.SearchRequest;
import com.domainknowledge.support.ManualClock;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RetrievalServiceTest {

    private static final float[] VECTOR = {0.6f, 0.8f};

    private final EmbeddingService embeddings = mock(EmbeddingService.class);
    private final ChunkQueryService chunks = mock(ChunkQueryService.class);
    private final ManualClock clock = new ManualClock(Instant.parse("2026-12-04T12:00:00Z"));
    private final RetrievalService service = new RetrievalService(embeddings, chunks,
            RetrievalProperties.builder().defaultTopK(5).maxTopK(20).similarityThreshold(0.65).build(), clock,
            ObservationRegistry.NOOP);

    @BeforeEach
    void provider() {
        when(embeddings.embedQuery("trample")).thenReturn(VECTOR);
        when(embeddings.model()).thenReturn("fake");
    }

    @Test
    void searchesWithTheQueryVectorAndTheProviderModel() {
        SimilarChunk chunk = SimilarChunk.builder().chunkIndex(3).score(0.9).build();
        when(chunks.findSimilar(VECTOR, "fake", TEST_CALLER, 7)).thenReturn(List.of(chunk));

        assertThat(service.search(SearchRequest.builder().query("trample").topK(7).build(), TEST_CALLER).results())
                .containsExactly(chunk);
    }

    @Test
    void withoutTopKUsesTheDefault() {
        service.search(SearchRequest.builder().query("trample").build(), TEST_CALLER);

        verify(chunks).findSimilar(VECTOR, "fake", TEST_CALLER, 5);
    }

    @Test
    void topKAtTheMaximumIsAccepted() {
        service.search(SearchRequest.builder().query("trample").topK(20).build(), TEST_CALLER);

        verify(chunks).findSimilar(VECTOR, "fake", TEST_CALLER, 20);
    }

    @Test
    void topKOutOfRangeIsRejectedBeforeCallingTheProvider() {
        for (int topK : new int[] {0, -1, 21}) {
            assertThatThrownBy(() -> service.search(SearchRequest.builder().query("trample").topK(topK).build(), TEST_CALLER))
                    .isInstanceOf(InvalidSearchException.class)
                    .hasMessage("O topK deve ficar entre 1 e 20");
        }
        verifyNoInteractions(chunks);
        verify(embeddings, never()).embedQuery("trample");
    }

    /** O {@code /v1/search} mostra o top-k inteiro, abaixo do limiar inclusive. */
    @Test
    void searchDoesNotApplyTheThreshold() {
        when(chunks.findSimilar(VECTOR, "fake", TEST_CALLER, 5)).thenReturn(List.of(chunk(0, 0.81), chunk(1, 0.49)));

        assertThat(service.search(SearchRequest.builder().query("trample").build(), TEST_CALLER).results()).hasSize(2);
    }

    /** Spec 003, RF3: só o que fica no limiar ou acima dele é relevante, na ordem do score. */
    @Test
    void relevantAreTheChunksAtOrAboveTheThreshold() {
        SimilarChunk best = chunk(0, 0.81);
        SimilarChunk atThreshold = chunk(1, 0.65);
        when(chunks.findSimilar(VECTOR, "fake", TEST_CALLER, 5)).thenReturn(List.of(best, atThreshold, chunk(2, 0.64)));

        RelevantChunks relevant = service.findRelevant("trample", null, TEST_CALLER);

        assertThat(relevant.chunks()).containsExactly(best, atThreshold);
        assertThat(relevant.found()).isEqualTo(3);
        assertThat(relevant.bestScore()).isEqualTo(0.81);
    }

    @Test
    void withNothingAboveTheThresholdRelevantIsEmpty() {
        when(chunks.findSimilar(VECTOR, "fake", TEST_CALLER, 5)).thenReturn(List.of(chunk(0, 0.49)));

        RelevantChunks relevant = service.findRelevant("trample", null, TEST_CALLER);

        assertThat(relevant.isEmpty()).isTrue();
        assertThat(relevant.found()).isEqualTo(1);
        assertThat(relevant.bestScore()).isEqualTo(0.49);
    }

    @Test
    void withNoIndexedChunkThereIsNoBestScore() {
        RelevantChunks relevant = service.findRelevant("trample", null, TEST_CALLER);

        assertThat(relevant.isEmpty()).isTrue();
        assertThat(relevant.found()).isZero();
        assertThat(relevant.bestScore()).isNull();
    }

    /** Spec 003, RNF5: o tempo do embedding e o da busca saem separados pro log da pergunta. */
    @Test
    void measuresTheEmbeddingAndTheSearch() {
        when(embeddings.embedQuery("trample")).thenAnswer(call -> {
            clock.advance(Duration.ofMillis(400));
            return VECTOR;
        });
        when(chunks.findSimilar(eq(VECTOR), anyString(), eq(TEST_CALLER), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofMillis(30));
            return List.of();
        });

        RelevantChunks relevant = service.findRelevant("trample", 3, TEST_CALLER);

        assertThat(relevant.embeddingTime()).isEqualTo(Duration.ofMillis(400));
        assertThat(relevant.searchTime()).isEqualTo(Duration.ofMillis(30));
        verify(chunks).findSimilar(VECTOR, "fake", TEST_CALLER, 3);
    }

    @Test
    void findRelevantRejectsTopKOutOfRange() {
        assertThatThrownBy(() -> service.findRelevant("trample", 21, TEST_CALLER))
                .isInstanceOf(InvalidSearchException.class)
                .hasMessage("O topK deve ficar entre 1 e 20");
        verifyNoInteractions(chunks);
    }

    private static SimilarChunk chunk(int index, double score) {
        return SimilarChunk.builder().chunkIndex(index).score(score).build();
    }
}
