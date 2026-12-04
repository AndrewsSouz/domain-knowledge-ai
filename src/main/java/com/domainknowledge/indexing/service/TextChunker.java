package com.domainknowledge.indexing.service;

import com.domainknowledge.indexing.config.IndexingProperties;
import com.domainknowledge.indexing.model.Chunk;
import com.domainknowledge.indexing.model.TextSection;
import com.domainknowledge.shared.util.TokenEstimator;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Quebra o texto de um documento em trechos (<i>chunks</i>) do tamanho
 * configurado (spec 002, RF3; plan 002 §7).
 *
 * <ul>
 *   <li>Conserta parágrafo partido pelo PDF: o leitor de PDF às vezes vê fim
 *       de parágrafo no meio de uma frase (espaçamento irregular, virada de
 *       página). Um parágrafo que termina sem pontuação final, seguido de
 *       outro que começa com minúscula, vira um só.</li>
 *   <li>Junta parágrafos inteiros até o tamanho alvo; o parágrafo que não
 *       cabe abre o trecho seguinte.</li>
 *   <li>Parágrafo maior que o alvo é quebrado entre frases; frase maior que
 *       o alvo, no último espaço antes do limite.</li>
 *   <li>Sobreposição (<i>overlap</i>): o trecho novo começa com as últimas
 *       frases do anterior, até o tamanho configurado, sem cortar frase. Uma
 *       ideia cortada na divisa aparece inteira em pelo menos um dos dois.</li>
 * </ul>
 *
 * A divisão é genérica: não conhece a estrutura de nenhum documento. Um
 * trecho fica com até o tamanho alvo mais a sobreposição.
 */
@Component
@RequiredArgsConstructor
public class TextChunker {

    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n\\s*\\n");
    /** Palavra hifenizada na quebra de linha do PDF: "informa-\nção". */
    private static final Pattern LINE_HYPHENATION = Pattern.compile("(\\p{Ll})-\\n(\\p{Ll})");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    /** Pontuação que encerra uma frase, inclusive seguida de aspas ou parêntese. */
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?:;][\"”’)\\]]*$");
    private static final Locale SENTENCE_LOCALE = Locale.forLanguageTag("pt-BR");

    private final IndexingProperties properties;

    public List<Chunk> split(List<TextSection> sections) {
        int targetChars = TokenEstimator.chars(properties.chunk().targetTokens());
        int overlapChars = TokenEstimator.chars(properties.chunk().overlapTokens());

        List<Chunk> chunks = new ArrayList<>();
        List<Piece> current = new ArrayList<>();
        // Nenhum pedaço passa do alvo sozinho (pieces garante): quem estoura é
        // sempre o pedaço somado ao que já estava no trecho.
        for (Piece piece : pieces(sections, targetChars)) {
            current.add(piece);
            if (length(current) > targetChars) {
                current.removeLast();
                chunks.add(chunk(chunks.size(), current));
                current = overlap(current, overlapChars);
                current.add(piece);
            }
        }
        if (!current.isEmpty()) {
            chunks.add(chunk(chunks.size(), current));
        }
        return chunks;
    }

    /** Parágrafos do texto; os maiores que o alvo, já quebrados em frases. */
    private static List<Piece> pieces(List<TextSection> sections, int targetChars) {
        List<Piece> pieces = new ArrayList<>();
        int number = 0;
        for (Paragraph paragraph : paragraphs(sections)) {
            String text = paragraph.text();
            List<String> parts = text.length() <= targetChars
                    ? List.of(text)
                    : sentences(text).stream().flatMap(s -> cutAtSpaces(s, targetChars).stream()).toList();
            for (String part : parts) {
                // Frase de um parágrafo que atravessa a página: não dá pra saber
                // de qual das páginas ela veio, então cita as duas.
                pieces.add(Piece.builder()
                        .text(part)
                        .firstPage(paragraph.firstPage())
                        .lastPage(paragraph.lastPage())
                        .paragraph(number)
                        .build());
            }
            number++;
        }
        return pieces;
    }

    /** Parágrafos de todas as seções, em ordem, com o conserto dos partidos pelo PDF. */
    private static List<Paragraph> paragraphs(List<TextSection> sections) {
        List<Paragraph> paragraphs = new ArrayList<>();
        for (TextSection section : sections) {
            String text = LINE_HYPHENATION.matcher(section.text()).replaceAll("$1$2");
            for (String raw : PARAGRAPH_BREAK.split(text)) {
                String clean = WHITESPACE.matcher(raw).replaceAll(" ").strip();
                if (clean.isEmpty()) {
                    continue;
                }
                if (!paragraphs.isEmpty() && continues(paragraphs.getLast().text(), clean)) {
                    Paragraph previous = paragraphs.removeLast();
                    paragraphs.add(previous.toBuilder()
                            .text(previous.text() + " " + clean)
                            .lastPage(section.page())
                            .build());
                } else {
                    paragraphs.add(Paragraph.builder()
                            .text(clean).firstPage(section.page()).lastPage(section.page()).build());
                }
            }
        }
        return paragraphs;
    }

    /** O parágrafo anterior ficou sem fim de frase e o próximo começa no meio de uma. */
    private static boolean continues(String previous, String next) {
        return !SENTENCE_END.matcher(previous).find() && Character.isLowerCase(next.codePointAt(0));
    }

    /** O fim do trecho emitido que vai repetir no começo do próximo. */
    private static List<Piece> overlap(List<Piece> emitted, int overlapChars) {
        List<Piece> tail = new ArrayList<>();
        int size = 0;
        for (int i = emitted.size() - 1; i >= 0; i--) {
            Piece piece = emitted.get(i);
            List<String> sentences = sentences(piece.text());
            for (int j = sentences.size() - 1; j >= 0; j--) {
                String sentence = sentences.get(j);
                size += sentence.length() + 1;
                if (size > overlapChars) {
                    return tail;
                }
                tail.addFirst(piece.toBuilder().text(sentence).build());
            }
        }
        return tail;
    }

    private static Chunk chunk(int index, List<Piece> pieces) {
        return Chunk.builder()
                .index(index)
                .content(join(pieces))
                .pageStart(pieces.getFirst().firstPage())
                .pageEnd(pieces.getLast().lastPage())
                .build();
    }

    /** Pedaços do mesmo parágrafo juntam com espaço; parágrafos, com linha em branco. */
    private static String join(List<Piece> pieces) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pieces.size(); i++) {
            if (i > 0) {
                text.append(pieces.get(i).paragraph() == pieces.get(i - 1).paragraph() ? " " : "\n\n");
            }
            text.append(pieces.get(i).text());
        }
        return text.toString();
    }

    private static int length(List<Piece> pieces) {
        return join(pieces).length();
    }

    private static List<String> sentences(String text) {
        BreakIterator iterator = BreakIterator.getSentenceInstance(SENTENCE_LOCALE);
        iterator.setText(text);
        List<String> sentences = new ArrayList<>();
        for (int start = iterator.first(), end = iterator.next(); end != BreakIterator.DONE;
                start = end, end = iterator.next()) {
            String sentence = text.substring(start, end).strip();
            if (!sentence.isEmpty()) {
                sentences.add(sentence);
            }
        }
        return sentences;
    }

    /** Frase maior que o alvo: corta no último espaço antes do limite. */
    private static List<String> cutAtSpaces(String sentence, int targetChars) {
        List<String> parts = new ArrayList<>();
        String rest = sentence;
        while (rest.length() > targetChars) {
            int cut = rest.lastIndexOf(' ', targetChars);
            if (cut <= 0) {
                cut = targetChars;
            }
            parts.add(rest.substring(0, cut).strip());
            rest = rest.substring(cut).strip();
        }
        if (!rest.isEmpty()) {
            parts.add(rest);
        }
        return parts;
    }

    /** Parágrafo do texto, com a página onde começa e a página onde termina. */
    @Builder(toBuilder = true)
    private record Paragraph(String text, Integer firstPage, Integer lastPage) {
    }

    /**
     * Parágrafo inteiro, ou frase de um parágrafo grande.
     *
     * @param paragraph número do parágrafo de origem, pra saber como juntar
     */
    @Builder(toBuilder = true)
    private record Piece(String text, Integer firstPage, Integer lastPage, int paragraph) {
    }
}
