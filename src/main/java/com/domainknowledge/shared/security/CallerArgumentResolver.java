package com.domainknowledge.shared.security;

import com.domainknowledge.shared.model.Caller;
import java.util.stream.Collectors;
import org.springframework.core.MethodParameter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Controller que declara um {@link Caller} como parâmetro recebe quem está
 * chamando, montado da autenticação que o {@link GatewayHeaderAuthenticationFilter}
 * fez: o id e os grupos. Assim só este pacote conhece o Spring Security
 * (ADR 0011); os domínios recebem um record comum.
 */
public class CallerArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return Caller.class.equals(parameter.getParameterType());
    }

    /**
     * @throws IllegalStateException se não há pessoa autenticada: a cadeia de
     *         segurança já devolve {@code 401} antes de chegar aqui, então é
     *         erro de configuração (rota fora de {@code /v1})
     */
    @Override
    public Caller resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new IllegalStateException("Requisição sem pessoa autenticada; a rota está fora de /v1?");
        }
        return Caller.builder()
                .id(authentication.getName())
                .groups(authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .collect(Collectors.toSet()))
                .build();
    }
}
