package com.domainknowledge.indexing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.indexing.config.IndexingProperties;
import com.domainknowledge.indexing.exception.NoExtractableTextException;
import com.domainknowledge.indexing.exception.TextExtractionException;
import com.domainknowledge.indexing.model.TextSection;
import com.domainknowledge.ingestion.model.DocumentType;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Texto do PDF por página e do DOCX inteiro; documento sem texto, protegido
 * ou grande demais falha (spec 002, RF1 e RF2).
 */
class TextExtractorTest {

    private final TextExtractor extractor = extractorWithLimit(1_000_000);

    @Test
    void pdfBecomesOneSectionPerPage() throws IOException {
        List<TextSection> sections = extractor.extract(fixture("travel-policy.pdf"), DocumentType.PDF);

        assertThat(sections).extracting(TextSection::page).containsExactly(1, 2, 3, 4);
        assertThat(sections.get(0).text()).startsWith("Política de Viagens Corporativas")
                .contains("1. Objetivo e abrangência");
        assertThat(sections.get(1).text()).contains("4. Hospedagem").doesNotContain("1. Objetivo");
        assertThat(sections.get(3).text()).contains("9. Disposições finais");
    }

    @Test
    void docxBecomesASingleSectionWithoutPage() throws IOException {
        List<TextSection> sections = extractor.extract(fixture("travel-policy.docx"), DocumentType.DOCX);

        assertThat(sections).singleElement().satisfies(section -> {
            assertThat(section.page()).isNull();
            assertThat(section.text()).startsWith("Política de Viagens Corporativas")
                    .contains("4. Hospedagem", "9. Disposições finais");
        });
    }

    @Test
    void paragraphsAreSeparatedByABlankLine() throws IOException {
        String text = extractor.extract(fixture("travel-policy.docx"), DocumentType.DOCX).getFirst().text();

        assertThat(text).contains("""
                1. Objetivo e abrangência

                Esta política define""");
    }

    /**
     * Os marcadores do PDF (o sumário lateral, um por seção) não são texto do
     * documento. O Tika os extrai no fim; nas regras completas, eram 695 mil
     * caracteres de títulos repetidos na última página (visto na D2).
     */
    @Test
    void pdfBookmarksAreNotText() throws IOException {
        List<TextSection> sections = extractor.extract(fixture("travel-policy.pdf"), DocumentType.PDF);

        String all = String.join("\n", sections.stream().map(TextSection::text).toList());
        assertThat(all).containsOnlyOnce("Objetivo e abrangência");
        assertThat(sections.getLast().text()).doesNotContain("Objetivo e abrangência");
    }

    @Test
    void pdfWithoutTextFails() throws IOException {
        byte[] blank = fixture("blank.pdf");

        assertThatThrownBy(() -> extractor.extract(blank, DocumentType.PDF))
                .isInstanceOf(NoExtractableTextException.class)
                .hasMessageContaining("OCR");
    }

    @Test
    void zipNamedDocxFails() throws IOException {
        byte[] zip = fixture("not-a-docx.docx");

        assertThatThrownBy(() -> extractor.extract(zip, DocumentType.DOCX))
                .isInstanceOf(TextExtractionException.class)
                .hasMessageStartingWith("Não foi possível ler o DOCX");
    }

    @Test
    void passwordProtectedPdfFails() throws IOException {
        byte[] encrypted = fixture("protected.pdf");

        assertThatThrownBy(() -> extractor.extract(encrypted, DocumentType.PDF))
                .isInstanceOf(TextExtractionException.class)
                .hasMessage("O documento é protegido por senha");
    }

    @Test
    void textOverTheLimitFails() throws IOException {
        byte[] pdf = fixture("travel-policy.pdf");

        assertThatThrownBy(() -> extractorWithLimit(1_000).extract(pdf, DocumentType.PDF))
                .isInstanceOf(TextExtractionException.class)
                .hasMessage("O texto do documento passa do limite de 1000 caracteres");
    }

    private static TextExtractor extractorWithLimit(int maxChars) {
        return new TextExtractor(IndexingProperties.builder()
                .chunk(IndexingProperties.Chunk.builder().targetTokens(500).overlapTokens(50).build())
                .extraction(IndexingProperties.Extraction.builder().maxChars(maxChars).build())
                .build());
    }

    private byte[] fixture(String name) throws IOException {
        try (InputStream content = getClass().getResourceAsStream("/fixtures/" + name)) {
            return content.readAllBytes();
        }
    }
}
