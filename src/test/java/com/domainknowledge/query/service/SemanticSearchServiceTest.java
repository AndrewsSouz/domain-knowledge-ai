package com.domainknowledge.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.domainknowledge.indexing.model.SimilarChunk;
import com.domainknowledge.indexing.service.ChunkQueryService;
import com.domainknowledge.infrastructure.ai.service.EmbeddingService;
import com.domainknowledge.query.config.SearchProperties;
import com.domainknowledge.query.exception.InvalidSearchException;
import com.domainknowledge.query.model.SearchRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SemanticSearchServiceTest {

    private static final float[] VECTOR = {0.6f, 0.8f};

    private final EmbeddingService embeddings = mock(EmbeddingService.class);
    private final ChunkQueryService chunks = mock(ChunkQueryService.class);
    private final SemanticSearchService service = new SemanticSearchService(embeddings, chunks,
            SearchProperties.builder().defaultTopK(5).maxTopK(20).build());

    @BeforeEach
    void provider() {
        when(embeddings.embedQuery("trample")).thenReturn(VECTOR);
        when(embeddings.model()).thenReturn("fake");
    }

    @Test
    void searchesWithTheQueryVectorAndTheProviderModel() {
        SimilarChunk chunk = SimilarChunk.builder().chunkIndex(3).score(0.9).build();
        when(chunks.findSimilar(VECTOR, "fake", 7)).thenReturn(List.of(chunk));

        assertThat(service.search(SearchRequest.builder().query("trample").topK(7).build()).results())
                .containsExactly(chunk);
    }

    @Test
    void withoutTopKUsesTheDefault() {
        service.search(SearchRequest.builder().query("trample").build());

        verify(chunks).findSimilar(VECTOR, "fake", 5);
    }

    @Test
    void topKAtTheMaximumIsAccepted() {
        service.search(SearchRequest.builder().query("trample").topK(20).build());

        verify(chunks).findSimilar(VECTOR, "fake", 20);
    }

    @Test
    void topKOutOfRangeIsRejectedBeforeCallingTheProvider() {
        for (int topK : new int[] {0, -1, 21}) {
            assertThatThrownBy(() -> service.search(SearchRequest.builder().query("trample").topK(topK).build()))
                    .isInstanceOf(InvalidSearchException.class)
                    .hasMessage("O topK deve ficar entre 1 e 20");
        }
        verifyNoInteractions(chunks);
        verify(embeddings, never()).embedQuery("trample");
    }
}
