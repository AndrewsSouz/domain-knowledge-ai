package com.domainknowledge.shared.config;

import com.domainknowledge.shared.model.Caller;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.List;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Documentação da API: a spec OpenAPI em {@code /v3/api-docs} e o Swagger UI
 * em {@code /swagger-ui.html}, só com os endpoints de {@code /v1}.
 *
 * <p>Quem chama vem nos cabeçalhos do gateway (ADR 0011), declarados como
 * esquema de segurança: no Swagger UI, "Authorize" preenche os dois em toda
 * requisição. O {@link Caller} dos controllers sai da spec, porque não é
 * parâmetro da requisição: é montado a partir desses cabeçalhos.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    public static final String DOCUMENTS = "Documentos";
    public static final String SEARCH = "Busca";
    public static final String QUESTIONS = "Perguntas";
    public static final String CONVERSATIONS = "Conversas";

    private static final String USER = "user";
    private static final String GROUPS = "groups";

    static {
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(Caller.class);
    }

    @Bean
    OpenAPI openApi(GatewayProperties gateway, ObjectProvider<BuildProperties> build) {
        BuildProperties properties = build.getIfAvailable();
        return new OpenAPI()
                .info(new Info()
                        .title("domain-knowledge-ai")
                        .version(properties == null ? null : properties.getVersion())
                        .description("""
                                RAG corporativo: documentos sobem pela API, são indexados de forma \
                                assíncrona, e a pergunta em linguagem natural volta respondida com as \
                                fontes. Quem chama vem nos cabeçalhos que o gateway põe depois de \
                                autenticar; a resposta só usa os documentos que essa pessoa lê.""")
                        .license(new License().name("MIT")))
                .components(new Components()
                        .addSecuritySchemes(USER, header(gateway.userHeader(), "Quem chama (obrigatório)."))
                        .addSecuritySchemes(GROUPS, header(gateway.groupsHeader(),
                                "Grupos de quem chama, separados por vírgula (ex.: todos).")))
                .addSecurityItem(new SecurityRequirement().addList(USER).addList(GROUPS))
                // Na ordem do fluxo, que o Swagger UI segue.
                .tags(List.of(
                        tag(DOCUMENTS, "Enviar documentos e acompanhar a indexação."),
                        tag(SEARCH, "Ver quais trechos uma pergunta recupera, sem gerar resposta."),
                        tag(QUESTIONS, "Perguntas avulsas, respondidas com as fontes."),
                        tag(CONVERSATIONS, "Perguntas em sequência, com memória do que já foi perguntado.")));
    }

    private static Tag tag(String name, String description) {
        return new Tag().name(name).description(description);
    }

    private static SecurityScheme header(String name, String description) {
        return new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.HEADER)
                .name(name)
                .description(description);
    }
}
