package com.domainknowledge.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;

/** Spec 004, RF1 e A7: leitura e normalização dos cabeçalhos do gateway. */
class GatewayHeadersTest {

    private final GatewayHeaderAuthenticationFilter filter = new GatewayHeaderAuthenticationFilter("X-User-Id");
    private final GatewayGroupsDetailsSource groups = new GatewayGroupsDetailsSource("X-User-Groups");

    @Test
    void userIdIsTrimmed() {
        assertThat(filter.getPreAuthenticatedPrincipal(request("X-User-Id", "  ana  "))).isEqualTo("ana");
    }

    @Test
    void missingBlankOrTooLongUserIdIsNoIdentity() {
        assertThat(filter.getPreAuthenticatedPrincipal(new MockHttpServletRequest())).isNull();
        assertThat(filter.getPreAuthenticatedPrincipal(request("X-User-Id", "   "))).isNull();
        assertThat(filter.getPreAuthenticatedPrincipal(request("X-User-Id", "a".repeat(101)))).isNull();
        assertThat(filter.getPreAuthenticatedPrincipal(request("X-User-Id", "a".repeat(100)))).isNotNull();
    }

    @Test
    void groupsAreTrimmedLowercasedDeduplicatedAndSorted() {
        MockHttpServletRequest request = request("X-User-Groups", " RH , financeiro,, rh ");

        assertThat(authorities(request)).containsExactly("financeiro", "rh");
    }

    @Test
    void repeatedGroupsHeaderIsMerged() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-User-Groups", "rh");
        request.addHeader("X-User-Groups", "Todos");

        assertThat(authorities(request)).containsExactly("rh", "todos");
    }

    @Test
    void missingOrEmptyGroupsHeaderIsNoGroup() {
        assertThat(authorities(new MockHttpServletRequest())).isEmpty();
        assertThat(authorities(request("X-User-Groups", " , "))).isEmpty();
    }

    private List<String> authorities(MockHttpServletRequest request) {
        return groups.buildDetails(request).getGrantedAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
    }

    private static MockHttpServletRequest request(String header, String value) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(header, value);
        return request;
    }
}
