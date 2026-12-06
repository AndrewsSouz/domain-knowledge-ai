package com.domainknowledge.evaluation.service;

import com.domainknowledge.evaluation.model.RunConfiguration;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * A configuração da aplicação avaliada (spec 007, RF12), lida dos arquivos
 * que ela mesma lê: o {@code application.yml} (limiar, top-k, janela,
 * modelos) e o {@code .env} (provedor do LLM, chave do embedding). Uma
 * variável de ambiente ganha do {@code .env}, como na aplicação.
 */
public class RunConfigurationReader {

    private final YAMLMapper yaml = YAMLMapper.builder().build();

    /**
     * @param environment as variáveis de ambiente de quem roda a avaliação
     *                    (as mesmas do {@code bootRun} na mesma máquina)
     * @return sem a URL e a pessoa, que são de quem roda a avaliação
     */
    public RunConfiguration read(Path applicationYml, Path envFile, Map<String, String> environment) {
        JsonNode application = readYaml(applicationYml);
        Properties dotEnv = readEnv(envFile);
        String provider = setting("AI_CHAT_PROVIDER", environment, dotEnv, "none");
        String chatModel = switch (provider) {
            case "google-genai" -> text(application, "/spring/ai/google/genai/chat/model");
            case "openai" -> text(application, "/spring/ai/openai/chat/model");
            default -> null;
        };
        return RunConfiguration.builder()
                .chatProvider(provider)
                .chatModel(chatModel)
                .embeddingModel(text(application, "/ai/gemini/embedding-model"))
                .embeddingFake(setting("GEMINI_API_KEY", environment, dotEnv, "").isBlank())
                .similarityThreshold(required(application, "/retrieval/similarity-threshold").asDouble())
                .topK(required(application, "/retrieval/default-top-k").asInt())
                .historyWindow(required(application, "/conversation/history-window").asInt())
                .build();
    }

    private static String setting(String key, Map<String, String> environment, Properties dotEnv, String fallback) {
        String fromEnvironment = environment.get(key);
        if (fromEnvironment != null) {
            return fromEnvironment.strip();
        }
        return dotEnv.getProperty(key, fallback).strip();
    }

    private static String text(JsonNode tree, String pointer) {
        return required(tree, pointer).asString();
    }

    private static JsonNode required(JsonNode tree, String pointer) {
        JsonNode node = tree.at(pointer);
        if (node.isMissingNode() || node.isNull()) {
            throw new IllegalStateException("O application.yml não tem " + pointer.substring(1).replace('/', '.'));
        }
        return node;
    }

    private JsonNode readYaml(Path file) {
        try {
            return yaml.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Sem {@code .env}, valem os padrões da aplicação: LLM e embedding fake. */
    private static Properties readEnv(Path file) {
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return properties;
    }
}
