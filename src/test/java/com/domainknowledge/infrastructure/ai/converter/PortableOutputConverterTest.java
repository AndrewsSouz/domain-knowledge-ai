package com.domainknowledge.infrastructure.ai.converter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

/** Schema da resposta sem o {@code format} dos números, que o modo estrito da OpenAI recusa (plan 003 §6.4). */
class PortableOutputConverterTest {

    record Answer(boolean answered, String answer, List<Integer> citations, long tokens, double score,
            Instant at) {
    }

    /** O gerador do Spring AI põe "format" em número; é o que o Groq recusava. */
    @Test
    void springAiSchemaHasNumberFormats() {
        assertThat(new BeanOutputConverter<>(Answer.class).getJsonSchema()).contains("\"int32\"", "\"int64\"");
    }

    @Test
    void schemaHasNoNumberFormats() {
        String schema = new PortableOutputConverter<>(Answer.class).getJsonSchema();

        assertThat(schema)
                .doesNotContain("int32", "int64", "\"double\"")
                .contains("\"integer\"", "\"number\"", "\"date-time\"", "\"additionalProperties\" : false");
    }

    @Test
    void stillConvertsTheAnswer() {
        Answer answer = new PortableOutputConverter<>(Answer.class).convert("""
                {"answered": true, "answer": "ok [2]", "citations": [2], "tokens": 10, "score": 0.8,
                 "at": "2026-12-04T22:00:00Z"}""");

        assertThat(answer.citations()).containsExactly(2);
        assertThat(answer.at()).isEqualTo(Instant.parse("2026-12-04T22:00:00Z"));
    }
}
