package dev.owlwatch.operations;

import dev.owlwatch.identity.application.AccountLifecycle;
import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import java.util.UUID;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Convite para pessoa sem conta e confirmação de e-mail pelo link, sem sessão. Os fluxos não usam
 * /auth/register, portanto funcionam com o cadastro aberto desligado (padrão fora de dev).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccessFlowsIT extends DatabaseTestSupport {
    private static final String PASSWORD = "uma frase longa exclusiva";
    @Autowired JdbcTemplate db;
    @Autowired AccountLifecycle accounts;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    SessionUser admin;

    @BeforeEach
    void fixture() {
        UUID id = UUID.randomUUID(), org = UUID.randomUUID();
        String email = id + "@example.test";
        db.update("insert into organizations(id,name) values (?,?)", org, "Equipe Convites");
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                id,
                "Admin",
                email,
                passwords.encode(PASSWORD));
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        admin = new SessionUser(id, org, "Admin", email, Role.ADMIN, "", true);
    }

    private String mailToken(String email, String purpose) {
        String body =
                db.queryForObject(
                        "select body from mail_outbox where recipient=? and subject like ? order by created_at desc limit 1",
                        String.class,
                        email,
                        "%" + purpose + "%");
        var match = Pattern.compile("#token=([A-Za-z0-9_-]+)").matcher(body);
        assertThat(match.find()).isTrue();
        return match.group(1);
    }

    /** Endpoints públicos de acesso têm limite de 5/min por IP; cada teste usa sua origem. */
    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    @Test
    void invitedPersonWithoutAccountJoinsWithTheRoleAndEmailFromTheToken() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        accounts.invite(admin, email, "OPERATOR");
        String token = mailToken(email, "Convite");
        mvc.perform(
                        post("/api/v1/access/invite/preview")
                                .with(csrf())
                                .with(from("198.51.100.31"))
                                .contentType("application/json")
                                .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationName").value("Equipe Convites"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.accountExists").value(false));
        mvc.perform(
                        post("/api/v1/access/invite")
                                .with(csrf())
                                .with(from("198.51.100.31"))
                                .contentType("application/json")
                                .content(
                                        "{\"token\":\""
                                                + token
                                                + "\",\"displayName\":\"Nova Pessoa\",\"password\":\""
                                                + PASSWORD
                                                + "\",\"email\":\"attacker@example.test\"}"))
                .andExpect(status().isCreated());
        var row =
                db.queryForMap(
                        "select u.email,u.email_verified,m.role from app_users u join memberships m on m.user_id=u.id where u.email=?",
                        email);
        assertThat(row).containsEntry("email_verified", true).containsEntry("role", "OPERATOR");
        assertThat(
                        db.queryForObject(
                                "select count(*) from app_users where email='attacker@example.test'",
                                Integer.class))
                .isZero();
        // Uso único.
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.acceptAsNewUser(token, "Outra", PASSWORD));
        // A pessoa consegue entrar com a senha escolhida.
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .with(from("198.51.100.32"))
                                .param("email", email)
                                .param("password", PASSWORD))
                .andExpect(status().isNoContent());
    }

    @Test
    void existingAccountMustSignInToAcceptAndWeakPasswordsAreRejected() {
        accounts.invite(admin, admin.email(), "VIEWER");
        String token = mailToken(admin.email(), "Convite");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.acceptAsNewUser(token, "Duplicada", PASSWORD))
                .withMessageContaining("Entre e aceite");
        String fresh = UUID.randomUUID() + "@example.test";
        accounts.invite(admin, fresh, "VIEWER");
        String other = mailToken(fresh, "Convite");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.acceptAsNewUser(other, "Curta", "curta"));
        assertThat(
                        db.queryForObject(
                                "select used_at is null from identity_tokens where token_hash=?",
                                Boolean.class,
                                dev.owlwatch.identity.application.MfaService.hash(other)))
                .isTrue();
    }

    @Test
    void emailConfirmationWorksFromTheLinkWithoutASession() throws Exception {
        db.update("update app_users set email_verified=false where id=?", admin.id());
        accounts.requestVerification(admin);
        String token = mailToken(admin.email(), "Confirme");
        mvc.perform(
                        post("/api/v1/access/verify")
                                .with(csrf())
                                .with(from("198.51.100.33"))
                                .contentType("application/json")
                                .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk());
        assertThat(
                        db.queryForObject(
                                "select email_verified from app_users where id=?",
                                Boolean.class,
                                admin.id()))
                .isTrue();
        mvc.perform(
                        post("/api/v1/access/verify")
                                .with(csrf())
                                .with(from("198.51.100.33"))
                                .contentType("application/json")
                                .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void meExposesReadOnlyFlagInsteadOfFrontendHardcodingTheDemoId() throws Exception {
        mvc.perform(get("/api/v1/auth/me").with(user(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readOnly").value(false));
    }
}
