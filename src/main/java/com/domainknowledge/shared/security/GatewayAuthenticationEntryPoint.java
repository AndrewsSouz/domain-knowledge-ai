package com.domainknowledge.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code 401} em Problem Details, no mesmo formato dos outros erros da API,
 * quando a requisição chega sem a identidade do gateway (spec 004, RF1). Não
 * passa pelo {@code ApiExceptionHandler}: o erro sai da cadeia do Spring
 * Security, antes de chegar a qualquer controller.
 */
public class GatewayAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final JsonMapper json;
    private final String userHeader;

    public GatewayAuthenticationEntryPoint(JsonMapper json, String userHeader) {
        this.json = json;
        this.userHeader = userHeader;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException {
        HttpStatus status = HttpStatus.UNAUTHORIZED;
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "about:blank");
        problem.put("title", "Requisição sem identificação");
        problem.put("status", status.value());
        problem.put("detail", "A requisição não trouxe a identificação do gateway (%s).".formatted(userHeader));
        problem.put("instance", request.getRequestURI());
        response.setStatus(status.value());
        // Bytes em UTF-8 direto no corpo (o JSON é UTF-8), sem charset no
        // Content-Type, como os outros erros da API.
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), problem);
    }
}
