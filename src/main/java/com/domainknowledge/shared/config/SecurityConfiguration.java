package com.domainknowledge.shared.config;

import com.domainknowledge.shared.security.GatewayAuthenticationEntryPoint;
import com.domainknowledge.shared.security.GatewayGroupsDetailsSource;
import com.domainknowledge.shared.security.GatewayHeaderAuthenticationFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationProvider;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedGrantedAuthoritiesUserDetailsService;
import tools.jackson.databind.json.JsonMapper;

/**
 * A aplicação não autentica ninguém (ADR 0011): o gateway na frente já
 * autenticou e repassa quem é a pessoa e os grupos dela em cabeçalhos. Aqui
 * o Spring Security só lê esses cabeçalhos e devolve {@code 401} a quem
 * chegou sem eles.
 *
 * <ul>
 *   <li>Sem sessão e sem CSRF: é uma API sem cookie, cada requisição traz a
 *       identidade.</li>
 *   <li>{@code /actuator/**} aberto: quem chama é a infraestrutura (health
 *       check), não uma pessoa.</li>
 *   <li>{@code /error} aberto: sem isso, um erro numa requisição
 *       identificada viraria {@code 401} no despacho pra página de erro.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(GatewayProperties.class)
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, GatewayProperties gateway,
            PreAuthenticatedAuthenticationProvider provider, JsonMapper json) {
        GatewayHeaderAuthenticationFilter headers = new GatewayHeaderAuthenticationFilter(gateway.userHeader());
        headers.setAuthenticationDetailsSource(new GatewayGroupsDetailsSource(gateway.groupsHeader()));
        headers.setAuthenticationManager(new ProviderManager(provider));
        return http
                // CSRF explora a credencial que o navegador manda sozinho
                // (cookie de sessão). Aqui não há sessão nem cookie: quem chama
                // vem nos cabeçalhos do gateway, que outro site não consegue pôr.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilter(headers)
                .authorizeHttpRequests(requests -> requests
                        // Fora de /v1: o gateway não os encaminha (ADR 0011).
                        .requestMatchers("/actuator/**", "/error").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/v1/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(new GatewayAuthenticationEntryPoint(json, gateway.userHeader())))
                .build();
    }

    /**
     * Monta a autenticação com os grupos que o filtro leu do cabeçalho. Como
     * bean, também faz o Boot não criar o usuário padrão com senha gerada.
     */
    @Bean
    PreAuthenticatedAuthenticationProvider gatewayAuthenticationProvider() {
        PreAuthenticatedAuthenticationProvider provider = new PreAuthenticatedAuthenticationProvider();
        provider.setPreAuthenticatedUserDetailsService(new PreAuthenticatedGrantedAuthoritiesUserDetailsService());
        return provider;
    }
}
