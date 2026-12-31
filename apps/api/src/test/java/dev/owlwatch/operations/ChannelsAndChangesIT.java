package dev.owlwatch.operations;

import dev.owlwatch.changes.application.ChangeLog;
import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.incidents.application.IncidentService;
import dev.owlwatch.monitoring.application.*;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.notifications.application.*;
import dev.owlwatch.notifications.infrastructure.*;
import dev.owlwatch.reporting.application.ReportingService;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.security.SecretCipher;
import dev.owlwatch.support.DatabaseTestSupport;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import java.net.URI;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(
        properties = {
            "owlwatch.allowed-hosts=authorized.example",
            "OWLWATCH_MFA_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        })
@AutoConfigureMockMvc
class ChannelsAndChangesIT extends DatabaseTestSupport {
    private static final String WEBHOOK =
            "https://discord.com/api/webhooks/123456789012345678/" + "a".repeat(68);
    @Autowired JdbcTemplate db;
    @Autowired ServiceCatalog catalog;
    @Autowired CheckCoordinator coordinator;
    @Autowired IncidentService incidents;
    @Autowired NotificationService notifications;
    @Autowired AlertChannels channels;
    @Autowired ChangeLog changes;
    @Autowired ReportingService reporting;
    @Autowired SecretCipher cipher;
    @Autowired MockMvc mvc;
    SessionUser user;
    UUID service;

    /** Registra o que seria enviado e devolve a resposta combinada. */
    static class FakeSender extends ChannelSender {
        final List<String> sent = new ArrayList<>();
        Delivery answer = new Delivery(true, false, 0);

        @Override
        public Delivery send(
                String kind, URI url, String severity, String title, String message, String link) {
            sent.add(url + "|" + severity + "|" + title + "|" + message + "|" + link);
            return answer;
        }
    }

    @BeforeEach
    void fixture() {
        db.update("update monitored_services set enabled=false");
        db.update("delete from alert_channels");
        user = tenant(Role.ADMIN);
        service = service(user);
    }

    private SessionUser tenant(Role role) {
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.test";
        db.update("insert into organizations(id,name) values (?,?)", org, "Channels Test");
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                id,
                "Operator",
                email,
                "dummy");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,?)",
                UUID.randomUUID(),
                org,
                id,
                role.name());
        return new SessionUser(id, org, "Operator", email, role, "dummy", true);
    }

    private UUID service(SessionUser owner) {
        return (UUID)
                catalog.save(
                                owner,
                                null,
                                new ServiceCatalog.ServiceInput(
                                        "Payments",
                                        "",
                                        "https://authorized.example/health",
                                        "STAGING",
                                        "Ops",
                                        "payments",
                                        "HIGH",
                                        30,
                                        2000,
                                        500,
                                        200,
                                        "ok",
                                        "Check logs",
                                        99,
                                        true,
                                        true,
                                        null,
                                        null,
                                        null))
                        .get("id");
    }

    private void fail(int times) {
        for (int i = 0; i < times; i++) {
            db.update(
                    "update monitored_services set next_check_at=now(),lease_until=null,lease_token=null where id=?",
                    service);
            var task =
                    coordinator.claim(8).stream()
                            .filter(t -> t.id().equals(service))
                            .findFirst()
                            .orElseThrow();
            assertThat(
                            coordinator.complete(
                                    task, new ProbeResult(503, 40L, "FAILED", "HTTP_STATUS", null)))
                    .isTrue();
        }
    }

    private ChannelDispatcher dispatcher(ChannelSender sender) {
        return new ChannelDispatcher(
                db, sender, cipher, new SimpleMeterRegistry(), "http://localhost:3000", true);
    }

    private UUID incident() {
        return db.queryForObject(
                "select id from incidents where service_id=?", UUID.class, service);
    }

    private String token(SessionUser owner) {
        return (String) changes.createToken(owner, "GitHub Actions").get("token");
    }

    private ResultActions deploy(String token, UUID target, String version) throws Exception {
        return mvc.perform(
                post("/api/v1/ingest/deployments")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(
                                "{\"serviceId\":\""
                                        + target
                                        + "\",\"version\":\""
                                        + version
                                        + "\"}"));
    }

    @Test
    void incidentAlertReachesTheChannelWithCauseDeployAndLink() throws Exception {
        channels.create(user, "DISCORD", "Plantão", WEBHOOK, "CRITICAL");
        deploy(token(user), service, "v1.4.0").andExpect(status().isCreated());
        fail(3);
        var sender = new FakeSender();
        dispatcher(sender).dispatch();
        dispatcher(sender).dispatch();
        assertThat(sender.sent).hasSize(1);
        assertThat(sender.sent.getFirst())
                .startsWith(WEBHOOK + "|CRITICAL|Incidente: Payments|")
                .contains("HTTP 503 (esperado 200)", "Último deploy: v1.4.0")
                .endsWith("|http://localhost:3000/incidents/" + incident());
        assertThat(
                        db.queryForObject(
                                "select link_path from notifications where user_id=?",
                                String.class,
                                user.id()))
                .isEqualTo("/incidents/" + incident());
    }

    @Test
    void severityFilterKeepsWarningsOutOfACriticalChannel() {
        channels.create(user, "DISCORD", "Crítico", WEBHOOK, "CRITICAL");
        channels.create(user, "DISCORD", "Tudo", WEBHOOK, "WARNING");
        notifications.publish(user.organizationId(), service, "k", "WARNING", "T", "M");
        notifications.publish(user.organizationId(), service, "k", "WARNING", "T", "M");
        assertThat(
                        db.queryForList(
                                "select c.name from channel_outbox o join alert_channels c on c.id=o.channel_id where o.organization_id=?",
                                String.class,
                                user.organizationId()))
                .containsExactly("Tudo");
    }

    @Test
    void temporaryFailureIsRetriedAndPermanentOneStops() {
        UUID id = (UUID) channels.create(user, "DISCORD", "Plantão", WEBHOOK, "WARNING").get("id");
        channels.test(user, id);
        assertThatExceptionOfType(RuleViolation.class).isThrownBy(() -> channels.test(user, id));
        var sender = new FakeSender();
        sender.answer = new ChannelSender.Delivery(false, false, 90);
        dispatcher(sender).dispatch();
        var row =
                db.queryForMap(
                        "select status,attempts,next_attempt_at>now()+interval '80 seconds' as waits from channel_outbox where channel_id=?",
                        id);
        assertThat(row).containsEntry("status", "PENDING").containsEntry("waits", true);
        db.update("update channel_outbox set next_attempt_at=now() where channel_id=?", id);
        sender.answer = new ChannelSender.Delivery(false, true, 0);
        dispatcher(sender).dispatch();
        assertThat(channels.list(user.organizationId()).getFirst())
                .containsEntry("lastStatus", "FAILED");
    }

    @Test
    void webhookIsEncryptedNeverReturnedAndRestrictedToAdminsOfTheTenant() throws Exception {
        UUID id = (UUID) channels.create(user, "DISCORD", "Plantão", WEBHOOK, "WARNING").get("id");
        assertThat(
                        db.queryForObject(
                                "select url_secret from alert_channels where id=?",
                                String.class,
                                id))
                .doesNotContain("discord");
        mvc.perform(get("/api/v1/notifications/channels").with(user(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Plantão"))
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString("webhooks"))));
        var operator = tenant(Role.OPERATOR);
        for (String path : List.of("/api/v1/notifications/channels", "/api/v1/integrations/tokens"))
            mvc.perform(get(path).with(user(operator))).andExpect(status().isForbidden());
        var stranger = tenant(Role.ADMIN);
        mvc.perform(
                        delete("/api/v1/notifications/channels/" + id)
                                .with(user(stranger))
                                .with(csrf()))
                .andExpect(status().isNotFound());
        channels.test(user, id);
        channels.delete(user, id);
        assertThat(
                        db.queryForObject(
                                "select count(*) from channel_outbox where channel_id=?",
                                Integer.class,
                                id))
                .isZero();
    }

    @Test
    void ruleMessagesReachTheClient() throws Exception {
        mvc.perform(
                        post("/api/v1/notifications/channels")
                                .with(user(user))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"kind\":\"DISCORD\",\"name\":\"Plantão\",\"url\":\"http://127.0.0.1/x\",\"minimumSeverity\":\"WARNING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail")
                                .value(
                                        org.hamcrest.Matchers.containsString(
                                                "URL de webhook inválida")));
    }

    @Test
    void ingestRequiresAValidTokenOfTheSameTenant() throws Exception {
        String token = token(user);
        assertThat(
                        db.queryForObject(
                                "select count(*) from integration_tokens where token_hash=?",
                                Integer.class,
                                token))
                .isZero();
        deploy("owl_" + "x".repeat(43), service, "v1").andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/api/v1/ingest/deployments")
                                .with(user(user))
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isUnauthorized());
        deploy(token(tenant(Role.ADMIN)), service, "v1").andExpect(status().isNotFound());
        deploy(token, service, "v 1").andExpect(status().isBadRequest());
        deploy(token, service, "v1").andExpect(status().isCreated());
        deploy(token, service, "v1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));
        UUID id = (UUID) changes.tokens(user.organizationId()).getFirst().get("id");
        changes.revokeToken(user, id);
        deploy(token, service, "v2").andExpect(status().isUnauthorized());
    }

    @Test
    void ingestIsRateLimitedPerToken() throws Exception {
        String token = token(user);
        for (int i = 0; i < 60; i++) deploy(token, service, "v1");
        deploy(token, service, "v1").andExpect(status().isTooManyRequests());
        deploy(token(user), service, "v1").andExpect(status().isOk());
    }

    @Test
    void incidentListsOnlyChangesFromTheHourBeforeItOpened() throws Exception {
        String token = token(user);
        deploy(token, service, "old");
        db.update(
                "update service_annotations set occurred_at=now()-interval '61 minutes' where service_id=?",
                service);
        deploy(token, service, "recent");
        fail(3);
        deploy(token, service, "after");
        @SuppressWarnings("unchecked")
        var recent =
                (List<Map<String, Object>>)
                        incidents.get(user.organizationId(), incident()).get("recentChanges");
        assertThat(recent).extracting(c -> c.get("version")).containsExactly("recent");
        assertThat(changes.deploymentHealth(user.organizationId(), service))
                .containsEntry("total", 3L)
                .containsEntry("followedByIncident", 1L);
    }

    @Test
    void incidentOfAPausedServiceCanBeClosedAndStopsReminding() {
        fail(3);
        UUID id = incident();
        assertThatExceptionOfType(RuleViolation.class)
                .isThrownBy(() -> incidents.act(user, id, "RESOLVE", "Desligado", null));
        db.update("update incidents set opened_at=now()-interval '1 hour' where id=?", id);
        catalog.pause(user, service, false);
        coordinator.reminders();
        assertThat(reminders(id)).isZero();
        db.update("update monitored_services set enabled=true where id=?", service);
        coordinator.reminders();
        coordinator.reminders();
        assertThat(reminders(id)).isEqualTo(1);
        db.update("update monitored_services set enabled=false where id=?", service);
        incidents.act(user, id, "RESOLVE", "Serviço desligado de propósito.", null);
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
    }

    private int reminders(UUID incident) {
        return db.queryForObject(
                "select count(*) from notifications where user_id=? and event_key like ?",
                Integer.class,
                user.id(),
                incident + ":reminder:%");
    }

    @Test
    void manualIncidentIsClosedByDecisionEvenWhenTheServiceIsUnhealthy() {
        UUID id =
                (UUID) incidents.open(user, service, "WARNING", "Relato de cliente", "").get("id");
        fail(1);
        incidents.act(user, id, "RESOLVE", "Relato não confirmado.", null);
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
    }

    @Test
    void sloAlertFiresForABurningServiceAndNotForAHealthyOne() {
        UUID healthy = service(user);
        for (UUID target : List.of(service, healthy))
            db.update(
                    "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,latency_ms,outcome) select gen_random_uuid(),?,?,t,t,40,? from (select now()-g*interval '20 seconds' as t from generate_series(1,1000) g) x",
                    user.organizationId(),
                    target,
                    target.equals(service) ? "FAILED" : "HEALTHY");
        reporting.sloAlerts();
        assertThat(
                        db.queryForList(
                                "select split_part(event_key,':slo:',1) from notifications where organization_id=? and event_key like '%:slo:%'",
                                String.class, user.organizationId()))
                .containsExactly(service.toString());
    }
}
