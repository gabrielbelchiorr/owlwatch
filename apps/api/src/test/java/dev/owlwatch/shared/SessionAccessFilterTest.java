package dev.owlwatch.shared;

import dev.owlwatch.shared.security.SessionAccessFilter;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.identity.domain.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class SessionAccessFilterTest {
    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate() {
        var user =
                new SessionUser(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "Lab",
                        "lab@example.test",
                        Role.ADMIN,
                        "dummy",
                        true);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(
                                user, null, user.getAuthorities()));
    }

    @ParameterizedTest
    @CsvSource({
        "GET,/actuator/health",
        "GET,/actuator/health/liveness",
        "GET,/actuator/health/readiness",
        "HEAD,/actuator/health/readiness"
    })
    void publicHealthDoesNotDependOnUserCookieValidation(String method, String path)
            throws Exception {
        authenticate();
        var db = mock(JdbcTemplate.class);
        var called = new AtomicBoolean();
        new SessionAccessFilter(db, new MockEnvironment())
                .doFilter(
                        new MockHttpServletRequest(method, path),
                        new MockHttpServletResponse(),
                        (req, res) -> called.set(true));
        assertThat(called).isTrue();
        verifyNoInteractions(db);
    }

    @Test
    void databaseOutageFailsClosedWithoutRevokingSession() throws Exception {
        authenticate();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var db = mock(JdbcTemplate.class);
        when(db.queryForList(anyString(), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("private database details"));
        var request = new MockHttpServletRequest("GET", "/api/v1/services");
        request.getSession().setAttribute("marker", "preserved");
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        new SessionAccessFilter(db, new MockEnvironment())
                .doFilter(request, response, (req, res) -> called.set(true));
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(response.getContentAsString()).doesNotContain("private database details");
        assertThat(called).isFalse();
        assertThat(request.getSession(false).getAttribute("marker")).isEqualTo("preserved");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
    }

    @Test
    void healthPrefixDoesNotCreateAnAuthorizationBypass() throws Exception {
        authenticate();
        var db = mock(JdbcTemplate.class);
        when(db.queryForList(anyString(), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("offline"));
        var response = new MockHttpServletResponse();
        new SessionAccessFilter(db, new MockEnvironment())
                .doFilter(
                        new MockHttpServletRequest("GET", "/actuator/health/readiness/other"),
                        response,
                        (req, res) -> {
                            throw new AssertionError("Unexpected bypass");
                        });
        assertThat(response.getStatus()).isEqualTo(503);
    }
}
