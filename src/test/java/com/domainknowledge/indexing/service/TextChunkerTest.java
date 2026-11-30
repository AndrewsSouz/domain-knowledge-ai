package com.domainknowledge.indexing.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.indexing.config.IndexingProperties;
import com.domainknowledge.indexing.model.TextChunk;
import com.domainknowledge.indexing.model.TextSection;
import com.domainknowledge.ingestion.model.DocumentType;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** A8: tamanho alvo, sobreposição, parágrafo preservado, texto curto e vazio. */
class TextChunkerTest {

    /** Alvo de 50 tokens (200 caracteres) e sobreposição de 10 (40 caracteres). */
    private final TextChunker chunker = chunker(50, 10);

    @Test
    void shortTextBecomesASingleChunk() {
        List<TextChunk> chunks = chunker.split(List.of(page(3, "Um parágrafo curto.")));

        assertThat(chunks).containsExactly(TextChunk.builder()
                .index(0).content("Um parágrafo curto.").pageStart(3).pageEnd(3).build());
    }

    @Test
    void emptyTextBecomesNoChunk() {
        assertThat(chunker.split(List.of())).isEmpty();
        assertThat(chunker.split(List.of(page(1, ""), page(2, "  \n\n  ")))).isEmpty();
    }

    @Test
    void chunksStayNearTheTargetSizeAndAreNumberedInOrder() {
        List<TextChunk> chunks = chunker.split(List.of(page(1, paragraphs(12, 80))));

        assertThat(chunks).hasSizeGreaterThan(3);
        assertThat(chunks).extracting(TextChunk::index)
                .containsExactlyElementsOf(IntStream.range(0, chunks.size()).boxed().toList());
        // Alvo (200) + sobreposição (40) + separador.
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.content().length()).isLessThanOrEqualTo(242));
    }

    @Test
    void paragraphsThatFitAreNeverSplit() {
        List<TextChunk> chunks = chunker.split(List.of(page(1, paragraphs(12, 80))));

        for (int i = 0; i < 12; i++) {
            String paragraph = paragraph(i, 80);
            assertThat(chunks).as("parágrafo %d inteiro em algum trecho", i)
                    .anySatisfy(chunk -> assertThat(chunk.content()).contains(paragraph));
        }
    }

    @Test
    void nextChunkStartsWithTheLastSentenceOfThePreviousOne() {
        String text = """
                Primeiro parágrafo com uma frase longa que ocupa bastante espaço no trecho, \
                quase o alvo inteiro dele. Frase final curta.

                Segundo parágrafo, que não cabe junto com o primeiro e por isso abre um novo trecho \
                com bastante texto pra passar do limite.""";

        List<TextChunk> chunks = chunker.split(List.of(page(1, text)));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).endsWith("Frase final curta.");
        assertThat(chunks.get(1).content()).startsWith("Frase final curta.\n\nSegundo parágrafo");
    }

    @Test
    void sentenceLongerThanTheOverlapIsNotRepeated() {
        String text = """
                Este parágrafo termina com uma frase comprida demais pra caber na sobreposição \
                configurada de quarenta caracteres.

                Segundo parágrafo, que não cabe junto com o primeiro e por isso abre um novo trecho \
                com bastante texto pra passar do limite.""";

        List<TextChunk> chunks = chunker.split(List.of(page(1, text)));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(1).content()).startsWith("Segundo parágrafo");
    }

    @Test
    void longParagraphIsSplitBetweenSentences() {
        String sentences = IntStream.range(0, 20)
                .mapToObj(i -> "Esta é a frase número %d do parágrafo grande.".formatted(i))
                .reduce((a, b) -> a + " " + b).orElseThrow();

        List<TextChunk> chunks = chunker.split(List.of(page(1, sentences)));

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.content()).startsWith("Esta é a frase número");
            assertThat(chunk.content()).endsWith("do parágrafo grande.");
        });
    }

    @Test
    void sentenceLongerThanTheTargetIsCutAtASpace() {
        String words = IntStream.range(0, 100).mapToObj(i -> "palavra" + i).reduce((a, b) -> a + " " + b).orElseThrow();

        List<TextChunk> chunks = chunker.split(List.of(page(1, words)));

        assertThat(chunks).hasSizeGreaterThan(1);
        List<String> wordsInChunks = chunks.stream()
                .flatMap(chunk -> List.of(chunk.content().split(" ")).stream())
                .toList();
        // Nenhuma palavra cortada no meio: toda palavra dos trechos existe no original.
        assertThat(words.split(" ")).containsAll(wordsInChunks);
        assertThat(String.join(" ", wordsInChunks)).isEqualTo(words);
    }

    @Test
    void chunkRemembersTheFirstAndLastPage() {
        List<TextChunk> chunks = chunker.split(List.of(
                page(1, "Fim do capítulo, na primeira página."),
                page(2, "Começo do próximo, na segunda página.")));

        assertThat(chunks).singleElement().satisfies(chunk -> {
            assertThat(chunk.pageStart()).isEqualTo(1);
            assertThat(chunk.pageEnd()).isEqualTo(2);
            assertThat(chunk.content()).isEqualTo(
                    "Fim do capítulo, na primeira página.\n\nComeço do próximo, na segunda página.");
        });
    }

    @Test
    void docxChunksHaveNoPage() {
        List<TextChunk> chunks = chunker.split(List.of(TextSection.builder().text(paragraphs(6, 80)).build()));

        assertThat(chunks).isNotEmpty().allSatisfy(chunk -> {
            assertThat(chunk.pageStart()).isNull();
            assertThat(chunk.pageEnd()).isNull();
        });
    }

    @Test
    void joinsLinesAndHyphenatedWordsOfThePdf() {
        List<TextChunk> chunks = chunker.split(List.of(page(1, "A infor-\nmação quebrada\nem linhas   e espaços.")));

        assertThat(chunks.getFirst().content()).isEqualTo("A informação quebrada em linhas e espaços.");
    }

    @Test
    void joinsAParagraphThatThePdfSplitInTheMiddleOfASentence() {
        List<TextChunk> chunks = chunker.split(List.of(
                page(7, "A regra vale para a criatura\n\nque está bloqueando."),
                page(8, "Esta frase termina sem ponto e\n\nContinua? Não: começa com maiúscula.")));

        assertThat(chunks.getFirst().content()).startsWith("""
                A regra vale para a criatura que está bloqueando.

                Esta frase termina sem ponto e

                Continua?""");
    }

    @Test
    void paragraphSplitByThePageBreakKeepsBothPages() {
        List<TextChunk> chunks = chunker.split(List.of(
                page(7, "Texto da página sete que continua"),
                page(8, "na página oito.")));

        assertThat(chunks).singleElement().satisfies(chunk -> {
            assertThat(chunk.content()).isEqualTo("Texto da página sete que continua na página oito.");
            assertThat(chunk.pageStart()).isEqualTo(7);
            assertThat(chunk.pageEnd()).isEqualTo(8);
        });
    }

    @Test
    void travelPolicyBecomesAFewChunksCoveringEveryPage() throws IOException {
        TextChunker realSize = chunker(500, 50);
        List<TextSection> pages = extractor().extract(fixture("travel-policy.pdf"), DocumentType.PDF);

        List<TextChunk> chunks = realSize.split(pages);

        assertThat(chunks).hasSizeBetween(3, 6);
        assertThat(chunks.getFirst().pageStart()).isEqualTo(1);
        assertThat(chunks.getLast().pageEnd()).isEqualTo(4);
        assertThat(chunks).anySatisfy(chunk -> assertThat(chunk.content()).contains("4. Hospedagem"));
    }

    private static TextSection page(int number, String text) {
        return TextSection.builder().page(number).text(text).build();
    }

    /** Parágrafos distintos de mais ou menos {@code size} caracteres. */
    private static String paragraphs(int count, int size) {
        return IntStream.range(0, count).mapToObj(i -> paragraph(i, size)).reduce((a, b) -> a + "\n\n" + b).orElseThrow();
    }

    private static String paragraph(int number, int size) {
        String start = "Parágrafo %d tem esta frase.".formatted(number);
        return start + " Complemento.".repeat(Math.max(0, (size - start.length()) / 13));
    }

    private static TextChunker chunker(int targetTokens, int overlapTokens) {
        return new TextChunker(properties(targetTokens, overlapTokens));
    }

    private static TextExtractor extractor() {
        return new TextExtractor(properties(500, 50));
    }

    private static IndexingProperties properties(int targetTokens, int overlapTokens) {
        return IndexingProperties.builder()
                .chunk(IndexingProperties.Chunk.builder().targetTokens(targetTokens).overlapTokens(overlapTokens).build())
                .extraction(IndexingProperties.Extraction.builder().maxChars(1_000_000).build())
                .build();
    }

    private byte[] fixture(String name) throws IOException {
        try (InputStream content = getClass().getResourceAsStream("/fixtures/" + name)) {
            return content.readAllBytes();
        }
    }
}
