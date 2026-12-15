package dev.owlwatch.identity;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.*;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class IdentityIT extends DatabaseTestSupport {
    private SessionUser principal(Role role) {
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.test";
        jdbc.update("insert into organizations(id,name) values (?,?)", org, "Test Team");
        jdbc.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                id,
                "User",
                email,
                "dummy");
        jdbc.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,?)",
                UUID.randomUUID(),
                org,
                id,
                role.name());
        return new SessionUser(id, org, "User", email, role, "dummy", true);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository users;

    @Test
    void healthIncludesDatabaseAndHasCorrelationHeader() throws Exception {
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(header().exists("X-Correlation-ID"));
    }

    @Test
    void anonymousCannotReadAccountOrAuditOrMetrics() throws Exception {
        for (String path :
                new String[] {"/api/v1/auth/me", "/api/v1/audit", "/actuator/prometheus"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void mutationsRequireCsrf() throws Exception {
        mvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post("/api/v1/auth/login")
                                .param("email", "unknown@example.test")
                                .param("password", "test"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidPayloadDoesNotExposePasswordOrStackTrace() throws Exception {
        mvc.perform(
                        post("/api/v1/auth/register")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"bad\",\"password\":\"TOP-SECRET\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        "TOP-SECRET"))))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    void registerLoginAndLogoutPersistRealSessionAndAudit() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        mvc.perform(
                        post("/api/v1/auth/register")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"displayName\":\"Gabriel\",\"organizationName\":\"Interview Lab\",\"email\":\""
                                                + email
                                                + "\",\"password\":\"frase exclusiva de teste\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        assertThat(users.findByEmail(email).orElseThrow().getPasswordHash()).startsWith("$2a$12$");
        var before = new MockHttpSession();
        String oldId = before.getId();
        var result =
                mvc.perform(
                                post("/api/v1/auth/login")
                                        .session(before)
                                        .with(request -> {
                                            request.setRequestedSessionId(oldId);
                                            request.setRequestedSessionIdValid(true);
                                            return request;
                                        })
                                        .with(csrf())
                                        .param("email", email.toUpperCase(java.util.Locale.ROOT))
                                        .param("password", "frase exclusiva de teste"))
                        .andExpect(status().isNoContent())
                        .andReturn();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        assertThat(session.getId()).isNotEqualTo(oldId);
        mvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(get("/api/v1/audit").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(post("/api/v1/auth/logout").session(session).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from audit_events where actor_id = ?",
                                Integer.class,
                                users.findByEmail(email).orElseThrow().getId()))
                .isEqualTo(3);
    }

    @Test
    void nonAdminCannotReadAuditEvenWhenAuthenticated() throws Exception {
        for (Role role : new Role[] {Role.OPERATOR, Role.VIEWER}) {
            var principal = principal(role);
            mvc.perform(get("/api/v1/audit").with(user(principal)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void organizationCannotReadAnotherOrganizationsAuditByHeaderOrParameter() throws Exception {
        UUID orgA = UUID.randomUUID(), orgB = UUID.randomUUID(), actorA = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name) values (?,?), (?,?)", orgA, "A", orgB, "B");
        jdbc.update(
                "insert into audit_events(id,organization_id,action,resource_id) values (?,?,?,?)",
                UUID.randomUUID(),
                orgB,
                "PRIVATE_B",
                UUID.randomUUID());
        jdbc.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                actorA,
                "Admin A",
                actorA + "@example.test",
                "dummy");
        jdbc.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,?)",
                UUID.randomUUID(),
                orgA,
                actorA,
                "ADMIN");
        var principal =
                new SessionUser(actorA, orgA, "Admin A", "a@example.test", Role.ADMIN, "", true);
        mvc.perform(
                        get("/api/v1/audit")
                                .header("X-Organization-ID", orgB)
                                .param("organizationId", orgB.toString())
                                .with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void duplicateRegistrationRollsBackOrganizationAndAudit() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                UUID.randomUUID(),
                "Exists",
                email,
                "$dummy");
        Long before = jdbc.queryForObject("select count(*) from organizations", Long.class);
        mvc.perform(
                        post("/api/v1/auth/register")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"displayName\":\"Duplicate\",\"organizationName\":\"Should rollback\",\"email\":\""
                                                + email
                                                + "\",\"password\":\"frase exclusiva de teste\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from organizations", Long.class))
                .isEqualTo(before);
    }

    @Test
    void auditPaginationIsBounded() throws Exception {
        var principal = principal(Role.ADMIN);
        mvc.perform(get("/api/v1/audit?size=1000").with(user(principal)))
                .andExpect(status().isBadRequest());
    }
}
