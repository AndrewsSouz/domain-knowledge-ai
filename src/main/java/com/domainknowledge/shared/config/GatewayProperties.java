package com.domainknowledge.shared.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Cabeçalhos que o gateway põe em cada requisição depois de autenticar a
 * pessoa ({@code gateway.*}, ADR 0011).
 *
 * @param userHeader   o identificador de quem chama
 * @param groupsHeader os grupos dessa pessoa, separados por vírgula
 */
@Builder
@Validated
@ConfigurationProperties("gateway")
public record GatewayProperties(@NotBlank String userHeader, @NotBlank String groupsHeader) {
}
