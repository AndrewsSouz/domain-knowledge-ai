package com.domainknowledge.indexing.util;

/** Acabamento do texto que o Tika extrai, antes de virar trechos. */
public final class ExtractedText {

    private ExtractedText() {
    }

    /**
     * O Tika já quebra a linha no fim do parágrafo, e o coletor acrescenta a
     * linha em branco: sobra espaço. Aqui fica no máximo uma linha em branco
     * entre parágrafos, sem espaço no fim das linhas.
     *
     * <p>Uma passada linha a linha, em tempo linear. A versão com
     * {@code replaceAll("[ \\t]+\n", ...)} era quadrática numa sequência longa
     * de espaços sem quebra de linha (a regex recomeça em cada espaço): o
     * texto vem de um arquivo enviado, e 80 mil espaços já levavam 34 s
     * (achado do Sonar, revisão da fatia 7).
     */
    public static String tidy(String text) {
        StringBuilder tidy = new StringBuilder(text.length());
        boolean previousBlank = false;
        for (String line : (Iterable<String>) text.lines()::iterator) {
            String content = line.stripTrailing();
            boolean blank = content.isEmpty();
            if (!(blank && previousBlank)) {
                tidy.append(content).append('\n');
            }
            previousBlank = blank;
        }
        return tidy.toString().strip();
    }
}
