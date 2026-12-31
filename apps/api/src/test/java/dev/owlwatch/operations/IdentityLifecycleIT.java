package dev.owlwatch.operations;

import dev.owlwatch.identity.application.*;
import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.notifications.infrastructure.MailDispatcher;
import dev.owlwatch.support.DatabaseTestSupport;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
        properties = {
            "OWLWATCH_MFA_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "OWLWATCH_TELEMETRY_KEY=test-only-telemetry-key-0123456789abcd"
        })
@AutoConfigureMockMvc
class IdentityLifecycleIT extends DatabaseTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired AccountLifecycle accounts;
    @Autowired MfaService mfa;
    @Autowired NotificationService notifications;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    SessionUser u;
    String raw = "uma frase exclusiva de testes";

    @BeforeEach
    void fixture() {
        u = create();
    }

    SessionUser create() {
        UUID id = UUID.randomUUID(), org = UUID.randomUUID();
        String email = id + "@example.test", hash = passwords.encode(raw);
        db.update("insert into organizations(id,name) values (?,?)", org, "Identity Test");
        db.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                id,
                "Gabriel",
                email,
                hash);
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        return new SessionUser(id, org, "Gabriel", email, Role.ADMIN, hash, true);
    }

    String mailToken(String email, String purpose) {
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

    @Test
    void resetUsesHashedSingleUseTokenAndRevokesSessions() throws Exception {
        accounts.requestReset(u.email());
        String token = mailToken(u.email(), "Recuperação");
        assertThat(
                        db.queryForObject(
                                "select token_hash from identity_tokens where user_id=?",
                                String.class,
                                u.id()))
                .isEqualTo(MfaService.hash(token));
        accounts.reset(token, "uma nova frase exclusiva de teste");
        assertThat(
                        passwords.matches(
                                "uma nova frase exclusiva de teste",
                                db.queryForObject(
                                        "select password_hash from app_users where id=?",
                                        String.class,
                                        u.id())))
                .isTrue();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.reset(token, "outra frase exclusiva para teste"));
        mvc.perform(get("/api/v1/auth/me").with(user(u))).andExpect(status().isUnauthorized());
    }

    @Test
    void verificationIsUserBoundAndSingleUse() {
        accounts.requestVerification(u);
        String token = mailToken(u.email(), "Confirme");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.verify(token, UUID.randomUUID()));
        accounts.verify(token, u.id());
        assertThat(
                        db.queryForObject(
                                "select email_verified from app_users where id=?",
                                Boolean.class,
                                u.id()))
                .isTrue();
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.verify(token, u.id()));
    }

    @Test
    void invitationsCannotBeAcceptedByAnotherEmailAndLastAdminCannotBeRemoved() {
        var invited = create();
        accounts.invite(u, invited.email(), "OPERATOR");
        String token = mailToken(invited.email(), "Convite");
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.accept(u, token));
        accounts.accept(invited, token);
        assertThat(
                        db.queryForObject(
                                "select role from memberships where organization_id=? and user_id=?",
                                String.class,
                                u.organizationId(),
                                invited.id()))
                .isEqualTo("OPERATOR");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> accounts.member(u, u.id(), "VIEWER", false));
        accounts.member(u, invited.id(), "VIEWER", false);
        assertThat(
                        db.queryForObject(
                                "select session_version from app_users where id=?",
                                Long.class,
                                invited.id()))
                .isEqualTo(1);
    }

    @Test
    void mfaCannotBeBypassedAndRecoveryCodesAreSingleUse() throws Exception {
        var setup = (Map<?, ?>) mfa.begin(u, raw);
        String secret = (String) setup.get("secret");
        byte[] decoded = decode(secret);
        String code = MfaService.totp(decoded, System.currentTimeMillis() / 30000);
        var confirmed = (Map<?, ?>) mfa.confirm(u, code);
        var recovery = (List<?>) confirmed.get("recoveryCodes");
        assertThat(
                        db.queryForObject(
                                "select mfa_secret from app_users where id=?",
                                String.class,
                                u.id()))
                .doesNotContain(secret);
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .param("email", u.email())
                                .param("password", raw)
                                .param("code", "000000"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .param("email", u.email())
                                .param("password", raw)
                                .param("code", (String) recovery.getFirst()))
                .andExpect(status().isNoContent());
        mvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .param("email", u.email())
                                .param("password", raw)
                                .param("code", (String) recovery.getFirst()))
                .andExpect(status().isUnauthorized());
        assertThatThrownBy(() -> mfa.require(u.id(), code))
                .isInstanceOf(
                        org.springframework.security.authentication.BadCredentialsException.class);
    }

    @Test
    void organizationAdminCannotReadGlobalTelemetryButMachineCredentialCan() throws Exception {
        mvc.perform(get("/actuator/prometheus").with(user(u))).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        get("/actuator/prometheus")
                                .header(
                                        "Authorization",
                                        "Bearer test-only-telemetry-key-0123456789abcd"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_memory")));
    }

    @Test
    void emailOutboxRetriesThenClearsBodyAfterDelivery() {
        db.update(
                "update mail_outbox set next_attempt_at=now()+interval '1 day' where status='PENDING'");
        String key = "delivery:" + UUID.randomUUID();
        notifications.queueMail(
                u.organizationId(),
                u.id(),
                key,
                u.email(),
                "Test message",
                "isolated test contents");
        JavaMailSender sink = mock(JavaMailSender.class);
        doThrow(new org.springframework.mail.MailSendException("test failure"))
                .when(sink)
                .send(any(SimpleMailMessage.class));
        var dispatcher =
                new MailDispatcher(
                        db, sink, new SimpleMeterRegistry(), true, "owlwatch@example.test");
        dispatcher.dispatch();
        assertThat(
                        db.queryForObject(
                                "select attempts from mail_outbox where delivery_key=?",
                                Integer.class,
                                key))
                .isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "select status from mail_outbox where delivery_key=?",
                                String.class,
                                key))
                .isEqualTo("PENDING");
        reset(sink);
        db.update("update mail_outbox set next_attempt_at=now() where delivery_key=?", key);
        dispatcher.dispatch();
        assertThat(
                        db.queryForObject(
                                "select status from mail_outbox where delivery_key=?",
                                String.class,
                                key))
                .isEqualTo("SENT");
        assertThat(
                        db.queryForObject(
                                "select body from mail_outbox where delivery_key=?",
                                String.class,
                                key))
                .isEmpty();
    }

    @Test
    void notificationPreferenceRequiresVerifiedEmail() {
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        notifications.preferences(
                                u.organizationId(), u.id(), true, "WARNING", true));
    }

    private byte[] decode(String base32) {
        var out = new java.io.ByteArrayOutputStream();
        int bits = 0, value = 0;
        for (char c : base32.toCharArray()) {
            value = (value << 5) | "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((value >> (bits - 8)) & 255);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }
}
