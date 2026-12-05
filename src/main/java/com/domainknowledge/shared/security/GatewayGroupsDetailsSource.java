package com.domainknowledge.shared.security;

import com.domainknowledge.shared.util.GroupNames;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import org.springframework.security.authentication.AuthenticationDetailsSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedGrantedAuthoritiesWebAuthenticationDetails;

/**
 * Os grupos de quem chama, do cabeçalho do gateway (ADR 0011), viram as
 * <i>authorities</i> da autenticação: o
 * {@code PreAuthenticatedGrantedAuthoritiesUserDetailsService} do Spring
 * Security lê daqui. Normalizados pelo {@link GroupNames}; cabeçalho
 * ausente ou vazio é pessoa sem grupo nenhum.
 */
public class GatewayGroupsDetailsSource implements
        AuthenticationDetailsSource<HttpServletRequest, PreAuthenticatedGrantedAuthoritiesWebAuthenticationDetails> {

    private final String groupsHeader;

    public GatewayGroupsDetailsSource(String groupsHeader) {
        this.groupsHeader = groupsHeader;
    }

    @Override
    public PreAuthenticatedGrantedAuthoritiesWebAuthenticationDetails buildDetails(HttpServletRequest request) {
        List<GrantedAuthority> groups = GroupNames.normalize(Collections.list(request.getHeaders(groupsHeader)))
                .stream()
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
        return new PreAuthenticatedGrantedAuthoritiesWebAuthenticationDetails(request, groups);
    }
}
