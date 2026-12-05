package com.domainknowledge.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.authentication.preauth.RequestHeaderAuthenticationFilter;

/**
 * Lê quem está chamando no cabeçalho que o gateway pôs (ADR 0011). É a
 * pré-autenticação do Spring Security: alguém na frente já autenticou, e a
 * aplicação só recebe o resultado.
 *
 * <p>Sem o cabeçalho, em branco ou com mais de {@value #MAX_USER_ID_LENGTH}
 * caracteres, a requisição segue sem identidade, e a regra "{@code /v1/**}
 * exige autenticação" responde {@code 401}. O filtro da classe mãe, por
 * padrão, lança exceção quando falta o cabeçalho, mas lança antes do
 * tratamento de erro do Spring Security, o que daria {@code 500} (plan 004,
 * §1 item 3).
 */
public class GatewayHeaderAuthenticationFilter extends RequestHeaderAuthenticationFilter {

    static final int MAX_USER_ID_LENGTH = 100;

    private final String userHeader;

    public GatewayHeaderAuthenticationFilter(String userHeader) {
        this.userHeader = userHeader;
        setPrincipalRequestHeader(userHeader);
        setExceptionIfHeaderMissing(false);
    }

    @Override
    protected Object getPreAuthenticatedPrincipal(HttpServletRequest request) {
        String userId = request.getHeader(userHeader);
        if (userId == null || userId.isBlank() || userId.strip().length() > MAX_USER_ID_LENGTH) {
            return null;
        }
        return userId.strip();
    }
}
