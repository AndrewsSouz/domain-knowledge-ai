package com.domainknowledge.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.domainknowledge.shared.config.SecurityConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Pros {@code @WebMvcTest}: a cadeia de segurança de verdade (que o recorte
 * não carrega sozinho) e a identidade padrão do gateway em toda requisição,
 * como o {@link ApiClient} faz nos testes de integração. Cabeçalho mandado
 * pelo próprio teste vale sobre o padrão.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(SecurityConfiguration.class)
public class WebMvcGatewayIdentity {

    @Bean
    MockMvcBuilderCustomizer gatewayIdentity() {
        return builder -> builder.defaultRequest(get("/")
                .header(ApiClient.USER_HEADER, ApiClient.TEST_USER)
                .header(ApiClient.GROUPS_HEADER, ApiClient.DEFAULT_GROUP));
    }
}
