package com.domainknowledge.support;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Cliente HTTP dos testes de integração, já com a identidade que o gateway
 * poria (ADR 0011). Não lança exceção em {@code 4xx}/{@code 5xx}: os testes
 * conferem o status.
 *
 * <p>O padrão ({@link #TEST_USER} no grupo {@link #DEFAULT_GROUP}) serve aos
 * testes que não são de permissão. Os de permissão usam
 * {@link #as(int, String, String...)} com pessoas e grupos próprios, que não
 * passam pelo padrão.
 */
public final class ApiClient {

    public static final String USER_HEADER = "X-User-Id";
    public static final String GROUPS_HEADER = "X-User-Groups";
    public static final String TEST_USER = "test-user";
    public static final String DEFAULT_GROUP = "todos";

    private ApiClient() {
    }

    /** Como a pessoa padrão dos testes. */
    public static RestClient forPort(int port) {
        return as(port, TEST_USER, DEFAULT_GROUP);
    }

    /** Como {@code userId}, nos {@code groups} dados (nenhum: pessoa sem grupo). */
    public static RestClient as(int port, String userId, String... groups) {
        RestClient.Builder builder = base(port).defaultHeader(USER_HEADER, userId);
        if (groups.length > 0) {
            builder.defaultHeader(GROUPS_HEADER, String.join(",", groups));
        }
        return builder.build();
    }

    /** Sem a identidade do gateway: a requisição que não passou por ele. */
    public static RestClient anonymous(int port) {
        return base(port).build();
    }

    /**
     * Com o cliente HTTP do JDK, explícito. Sem isso, o Spring escolhe o
     * Apache HttpClient 5 (que vem com o SDK da AWS), e a estratégia padrão
     * dele repete sozinha a requisição que volta {@code 503} ou {@code 429},
     * POST inclusive: o teste veria a segunda resposta, não a do servidor.
     */
    private static RestClient.Builder base(int port) {
        return RestClient.builder()
                .requestFactory(new JdkClientHttpRequestFactory())
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> { });
    }
}
