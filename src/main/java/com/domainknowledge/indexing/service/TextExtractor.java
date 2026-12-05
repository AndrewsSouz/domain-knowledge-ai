package com.domainknowledge.indexing.service;

import com.domainknowledge.indexing.config.IndexingProperties;
import com.domainknowledge.indexing.exception.NoExtractableTextException;
import com.domainknowledge.indexing.exception.TextExtractionException;
import com.domainknowledge.indexing.model.TextSection;
import com.domainknowledge.ingestion.model.DocumentType;
import com.domainknowledge.shared.util.Causes;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.tika.exception.EncryptedDocumentException;
import org.apache.tika.exception.TikaException;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.microsoft.ooxml.OOXMLParser;
import org.apache.tika.parser.pdf.PDFParser;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Tira o texto de um PDF ou DOCX com o Apache Tika (spec 002, RF1 e RF2).
 *
 * <p>O parser é escolhido pelo tipo decidido no upload, não detectado de
 * novo: com detecção automática, um ZIP qualquer chamado {@code .docx} vira
 * texto vazio sem erro; com o parser do Office direto, ele falha como deve.
 *
 * <p>O Tika entrega o documento como XHTML. No PDF, cada página vem num
 * {@code <div class="page">}: é assim que cada trecho sabe de que página veio.
 */
@Component
@RequiredArgsConstructor
public class TextExtractor {

    private final IndexingProperties properties;

    /**
     * @return uma seção por página no PDF (inclusive página sem texto), ou uma
     *         seção só no DOCX
     * @throws TextExtractionException     arquivo ilegível, com senha ou grande demais
     * @throws NoExtractableTextException  arquivo sem nenhum texto
     */
    public List<TextSection> extract(byte[] content, DocumentType type) {
        SectionCollector collector = new SectionCollector(properties.extraction().maxChars());
        try (TikaInputStream input = TikaInputStream.get(content)) {
            parserFor(type).parse(input, collector, new Metadata(), parseContext());
        } catch (TikaException | SAXException | IOException e) {
            throw translate(e, type);
        }
        List<TextSection> sections = collector.sections(type == DocumentType.PDF);
        if (sections.stream().allMatch(section -> section.text().isBlank())) {
            throw new NoExtractableTextException();
        }
        return sections;
    }

    /** O parser pode embrulhar a causa (o limite de texto, a senha): procura na cadeia. */
    private static TextExtractionException translate(Exception error, DocumentType type) {
        for (Throwable cause : Causes.chain(error)) {
            if (cause instanceof TextLimitReachedException limitReached) {
                return new TextExtractionException(
                        "O texto do documento passa do limite de %d caracteres".formatted(limitReached.limit));
            }
            if (cause instanceof EncryptedDocumentException) {
                return new TextExtractionException("O documento é protegido por senha", error);
            }
        }
        return new TextExtractionException("Não foi possível ler o %s: %s".formatted(type, error.getMessage()), error);
    }

    /**
     * Sem os marcadores do PDF (o sumário lateral do leitor): o Tika os
     * extrai como texto no fim do documento, e eles só repetem os títulos.
     * Nas regras completas eram ~695 mil caracteres, ~40% dos trechos.
     */
    private static ParseContext parseContext() {
        PDFParserConfig pdf = new PDFParserConfig();
        pdf.setExtractBookmarksText(false);
        ParseContext context = new ParseContext();
        context.set(PDFParserConfig.class, pdf);
        return context;
    }

    private static Parser parserFor(DocumentType type) {
        return switch (type) {
            case PDF -> new PDFParser();
            case DOCX -> new OOXMLParser();
        };
    }

    /**
     * Recebe o XHTML do Tika e junta o texto por página. Fim de parágrafo,
     * título ou item de lista vira uma linha em branco, pra a divisão em
     * trechos respeitar parágrafos. Só o {@code <body>} conta: o
     * {@code <head>} traz metadados (o título do arquivo, por exemplo), que
     * não são texto do documento.
     */
    private static final class SectionCollector extends DefaultHandler {

        private static final Set<String> BLOCKS = Set.of(
                "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "blockquote", "pre");

        private final int maxChars;
        private final List<StringBuilder> pages = new ArrayList<>();
        private StringBuilder current = new StringBuilder();
        private boolean inBody;
        private int total;

        SectionCollector(int maxChars) {
            this.maxChars = maxChars;
            pages.add(current);
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            if ("body".equals(localName)) {
                inBody = true;
            } else if ("div".equals(localName) && "page".equals(attributes.getValue("class"))) {
                // O primeiro bloco guarda o que vier antes da primeira página
                // (no DOCX, tudo); a partir daqui, um bloco por página.
                current = new StringBuilder();
                pages.add(current);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            if ("body".equals(localName)) {
                inBody = false;
            } else if (BLOCKS.contains(localName)) {
                current.append("\n\n");
            } else if ("br".equals(localName)) {
                current.append('\n');
            } else if ("td".equals(localName) || "th".equals(localName)) {
                current.append(' ');
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) throws SAXException {
            if (!inBody) {
                return;
            }
            total += length;
            if (total > maxChars) {
                throw new TextLimitReachedException(maxChars);
            }
            current.append(ch, start, length);
        }

        @Override
        public void ignorableWhitespace(char[] ch, int start, int length) throws SAXException {
            characters(ch, start, length);
        }

        List<TextSection> sections(boolean paged) {
            if (!paged) {
                String all = String.join("\n\n", pages.stream().map(StringBuilder::toString).toList());
                return List.of(TextSection.builder().text(tidy(all)).build());
            }
            List<TextSection> sections = new ArrayList<>();
            // pages[0] é o que veio antes da primeira página: vai junto com ela.
            for (int page = 1; page < pages.size(); page++) {
                String text = page == 1 ? pages.get(0) + "\n\n" + pages.get(1) : pages.get(page).toString();
                sections.add(TextSection.builder().page(page).text(tidy(text)).build());
            }
            return sections;
        }

        /**
         * O Tika já quebra a linha no fim do parágrafo, e o coletor acrescenta a
         * linha em branco: sobra espaço. Aqui fica no máximo uma linha em branco
         * entre parágrafos, sem espaço no fim das linhas.
         */
        private static String tidy(String text) {
            return text.replaceAll("[ \\t]+\n", "\n")
                    .replaceAll("\n{3,}", "\n\n")
                    .strip();
        }
    }

    /** Interrompe a leitura assim que o texto passa do limite. */
    private static final class TextLimitReachedException extends SAXException {

        private final int limit;

        TextLimitReachedException(int limit) {
            super("limite de texto atingido");
            this.limit = limit;
        }
    }
}
