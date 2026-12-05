package com.domainknowledge.infrastructure.ai.converter;

import java.util.Set;
import org.springframework.ai.converter.BeanOutputConverter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Saída estruturada com um JSON Schema que todo provedor aceita (plan 003
 * §6.4). O gerador do Spring AI põe o {@code format} do OpenAPI em todo
 * número ({@code "type": "integer", "format": "int32"}), e o modo estrito da
 * API da OpenAI (o {@code json_schema} com {@code strict: true}, que o Groq
 * segue) só aceita {@code format} em texto: a pergunta voltava {@code 400}
 * "invalid JSON schema". O Spring AI já tira o {@code format} do schema das
 * ferramentas pelo mesmo motivo, mas não do da resposta.
 *
 * <p>Aqui sai o {@code format} de tudo que não é texto; o de texto
 * ({@code date-time}, {@code uuid}) fica, porque esse os provedores aceitam.
 * Nenhum provedor perde nada: o tipo continua {@code integer}.
 */
public class PortableOutputConverter<T> extends BeanOutputConverter<T> {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> TEXT = Set.of("string");

    public PortableOutputConverter(Class<T> type) {
        super(type);
    }

    /** Chamado pelo construtor da classe mãe: só usa o que é estático. */
    @Override
    protected String generateSchema() {
        JsonNode schema = JSON.readTree(super.generateSchema());
        removeNonTextFormats(schema);
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(schema);
    }

    private static void removeNonTextFormats(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("format")
                && !TEXT.contains(object.path("type").asString(""))) {
            object.remove("format");
        }
        for (JsonNode child : node.values()) {
            removeNonTextFormats(child);
        }
    }
}
