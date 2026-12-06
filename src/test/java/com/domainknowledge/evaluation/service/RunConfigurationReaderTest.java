package com.domainknowledge.evaluation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.evaluation.model.RunConfiguration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A configuração registrada no relatório vem dos arquivos que a aplicação lê (spec 007, RF12). */
class RunConfigurationReaderTest {

    private final RunConfigurationReader reader = new RunConfigurationReader();

    @TempDir
    Path dir;

    private Path applicationYml;
    private Path env;

    @BeforeEach
    void files() throws IOException {
        applicationYml = Files.writeString(dir.resolve("application.yml"), """
                spring:
                  ai:
                    model:
                      chat: ${AI_CHAT_PROVIDER:none}
                    google:
                      genai:
                        chat:
                          model: gemini-3.8-flash
                    openai:
                      chat:
                        model: openai/gpt-oss-120b
                ai:
                  gemini:
                    embedding-model: gemini-embedding-2
                retrieval:
                  default-top-k: 5
                  similarity-threshold: 0.65
                conversation:
                  history-window: 10
                """);
        env = dir.resolve(".env");
    }

    @Test
    void providerAndKeyFromTheEnvFile() throws IOException {
        Files.writeString(env, """
                # LLM
                AI_CHAT_PROVIDER=openai
                GEMINI_API_KEY=chave
                """);

        RunConfiguration config = reader.read(applicationYml, env, Map.of());

        assertThat(config.chatProvider()).isEqualTo("openai");
        assertThat(config.chatModel()).isEqualTo("openai/gpt-oss-120b");
        assertThat(config.chatFake()).isFalse();
        assertThat(config.embeddingModel()).isEqualTo("gemini-embedding-2");
        assertThat(config.embeddingFake()).isFalse();
        assertThat(config.similarityThreshold()).isEqualTo(0.65);
        assertThat(config.topK()).isEqualTo(5);
        assertThat(config.historyWindow()).isEqualTo(10);
    }

    /** Como na aplicação, a variável de ambiente ganha do .env. */
    @Test
    void environmentWinsOverTheEnvFile() throws IOException {
        Files.writeString(env, "AI_CHAT_PROVIDER=openai\n");

        RunConfiguration config = reader.read(applicationYml, env, Map.of("AI_CHAT_PROVIDER", "google-genai"));

        assertThat(config.chatModel()).isEqualTo("gemini-3.8-flash");
    }

    @Test
    void withoutEnvFileBothAreFake() {
        RunConfiguration config = reader.read(applicationYml, env, Map.of());

        assertThat(config.chatProvider()).isEqualTo("none");
        assertThat(config.chatFake()).isTrue();
        assertThat(config.embeddingFake()).isTrue();
    }

    @Test
    void missingPropertyIsNamed() throws IOException {
        Files.writeString(applicationYml, "retrieval:\n  default-top-k: 5\n");

        assertThatThrownBy(() -> reader.read(applicationYml, env, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("O application.yml não tem ai.gemini.embedding-model");
    }

    /** As propriedades lidas existem no application.yml de verdade: renomear uma quebra aqui, não na avaliação. */
    @Test
    void readsTheRealApplicationYml() {
        RunConfiguration config = reader.read(Path.of("src/main/resources/application.yml"), env,
                Map.of("AI_CHAT_PROVIDER", "openai", "GEMINI_API_KEY", "chave"));

        assertThat(config.chatModel()).isNotBlank();
        assertThat(config.embeddingModel()).isNotBlank();
        assertThat(config.similarityThreshold()).isBetween(0.0, 1.0);
        assertThat(config.topK()).isPositive();
        assertThat(config.historyWindow()).isPositive();
    }
}
