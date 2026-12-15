package dev.owlwatch.identity;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class LoginThrottleIT extends DatabaseTestSupport {
    private static final String PASSWORD = "correct-horse-battery-staple";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;

    private String account() {
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.test";
        db.update("insert into organizations(id,name) values (?,?)", org, "Throttle Team");
        db.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                id,
                "Throttled",
                email,
                passwords.encode(PASSWORD));
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        return email;
    }

    /** Cada tentativa vem de um IP diferente: o limite por origem não protege este cenário. */
    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    @Test
    void distributedGuessingLocksTheAccountWithoutAffectingOthers() throws Exception {
        String victim = account(), bystander = account();
        for (int i = 0; i < 10; i++)
            mvc.perform(
                            post("/api/v1/auth/login")
                                    .with(csrf())
                                    .with(from("198.51.100." + (i + 1)))
                                    .param("email", victim.toUpperCase())
                                    .param("password", "wrong-password-attempt-" + i))
                    .andExpect(status().isUnauthorized());
        // Mesmo com a senha correta, a conta fica bloqueada até o fim da janela.
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .with(from("198.51.100.200"))
                                .param("email", victim)
                                .param("password", PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .with(from("198.51.100.200"))
                                .param("email", bystander)
                                .param("password", PASSWORD))
                .andExpect(status().isNoContent());
    }

    @Test
    void sessionStoresPrincipalWithoutPasswordHash() throws Exception {
        String email = account();
        var result =
                mvc.perform(
                                post("/api/v1/auth/login")
                                        .with(csrf())
                                        .with(from("198.51.100.201"))
                                        .param("email", email)
                                        .param("password", PASSWORD))
                        .andExpect(status().isNoContent())
                        .andReturn();
        var session = result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        var context = (SecurityContext) session.getAttribute("SPRING_SECURITY_CONTEXT");
        var principal = (SessionUser) context.getAuthentication().getPrincipal();
        assertThat(principal.email()).isEqualTo(email);
        assertThat(principal.getPassword()).isEmpty();
    }
}
