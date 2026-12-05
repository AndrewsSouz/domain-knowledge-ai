package com.domainknowledge.shared.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.Principal;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Põe quem fez a requisição no MDC (spec 004, RNF2): cada linha de log da
 * requisição sai com {@code [userId]}, ao lado do {@code [documentId]}.
 *
 * <p>Lê a pessoa pela {@code getUserPrincipal()}, da API de Servlet, e não
 * pelo Spring Security: depois de autenticar, o Spring Security embrulha a
 * requisição, e esse método passa a devolver quem foi autenticado. Por
 * isso o filtro precisa rodar <b>depois</b> da cadeia do Spring Security;
 * como bean sem ordem, o Boot o registra por último. Trocar o cabeçalho do
 * gateway por JWT (ADR 0011) não muda nada aqui.
 */
@Component
class UserLogContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Principal user = request.getUserPrincipal();
        if (user == null) {
            chain.doFilter(request, response);
            return;
        }
        try (var logContext = LogContext.userId(user.getName())) {
            chain.doFilter(request, response);
        }
    }
}
