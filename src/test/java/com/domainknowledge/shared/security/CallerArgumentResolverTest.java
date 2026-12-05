package com.domainknowledge.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.shared.model.Caller;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

/** Spec 004, RF1: a autenticação do filtro de cabeçalho vira um {@link Caller}. */
class CallerArgumentResolverTest {

    private final CallerArgumentResolver resolver = new CallerArgumentResolver();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void callerHasTheIdAndTheGroups() {
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken("ana", "N/A",
                List.of(new SimpleGrantedAuthority("rh"), new SimpleGrantedAuthority("todos"))));

        Caller caller = resolver.resolveArgument(null, null, null, null);

        assertThat(caller.id()).isEqualTo("ana");
        assertThat(caller.groups()).containsExactlyInAnyOrder("rh", "todos");
    }

    @Test
    void callerWithoutGroups() {
        SecurityContextHolder.getContext().setAuthentication(
                new PreAuthenticatedAuthenticationToken("ana", "N/A", List.of()));

        assertThat(resolver.resolveArgument(null, null, null, null).groups()).isEmpty();
    }

    @Test
    void withoutAuthenticationItIsAConfigurationError() {
        assertThatThrownBy(() -> resolver.resolveArgument(null, null, null, null))
                .isInstanceOf(IllegalStateException.class);
    }
}
