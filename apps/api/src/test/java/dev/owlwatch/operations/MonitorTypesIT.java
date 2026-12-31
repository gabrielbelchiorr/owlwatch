package dev.owlwatch.operations;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.*;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.monitoring.infrastructure.DomainRegistry;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "owlwatch.monitor-public-internet=true")
@AutoConfigureMockMvc
class MonitorTypesIT extends DatabaseTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired ServiceCatalog catalog;
    @Autowired CheckCoordinator coordinator;
    @Autowired DomainWatch domains;
    @Autowired MockMvc mvc;
    @MockitoBean DomainRegistry registry;
    SessionUser user;

    @BeforeEach
    void fixture() {
        db.update("update monitored_services set enabled=false");
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        db.update("insert into organizations(id,name) values (?,'Monitor Types')", org);
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,'Operator',?,'dummy',true)",
                id,
                id + "@example.test");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        user = as(id, org, Role.ADMIN);
    }

    private static SessionUser as(UUID id, UUID org, Role role) {
        return new SessionUser(id, org, "Operator", id + "@example.test", role, "dummy", true);
    }

    private UUID monitor(String endpoint, int interval, Integer threshold) {
        return (UUID)
                catalog.save(
                                user,
                                null,
                                new ServiceCatalog.ServiceInput(
                                        "Backup",
                                        "",
                                        endpoint,
                                        "PRODUCTION",
                                        "",
                                        "",
                                        "HIGH",
                                        interval,
                                        2000,
                                        500,
                                        200,
                                        "",
                                        "",
                                        99,
                                        true,
                                        false,
                                        null,
                                        threshold,
                                        60))
                        .get("id");
    }

    private Optional<CheckCoordinator.Task> claim(UUID id) {
        return coordinator.claim(8).stream().filter(t -> t.id().equals(id)).findFirst();
    }

    private void fail(UUID id) {
        db.update("update monitored_services set next_check_at=now() where id=?", id);
        coordinator.complete(
                claim(id).orElseThrow(),
                new ProbeResult(
                        500,
                        20L,
                        "FAILED",
                        "HTTP_STATUS",
                        null,
                        new ProbeResult.Details(
                                1, 2, 3, 4, "93.184.216.34", null, "HTTP 500\nserver: nginx")));
    }

    private int active(UUID id) {
        return db.queryForObject(
                "select count(*) from incidents where service_id=? and status<>'RESOLVED'",
                Integer.class,
                id);
    }

    @Test
    void heartbeatWaitsForTheFirstSignalThenOpensOnSilenceAndClosesOnTheNextOne() throws Exception {
        UUID id = monitor("heartbeat", 86400, null);
        String token = (String) catalog.heartbeat(user.organizationId(), id).get("token");
        db.update(
                "update monitored_services set next_check_at=now()-interval '1 day' where id=?",
                id);
        assertThat(claim(id)).as("nunca sinalizou: ainda sendo configurado").isEmpty();

        mvc.perform(get("/api/v1/ping/" + token)).andExpect(status().isOk());
        assertThat(catalog.get(user.organizationId(), id).get("status")).isEqualTo("UP");
        assertThat(claim(id)).as("dentro do prazo").isEmpty();

        db.update("update monitored_services set next_check_at=now() where id=?", id);
        coordinator.complete(claim(id).orElseThrow(), ProbeResult.failure("HEARTBEAT_MISSED"));
        assertThat(active(id)).isEqualTo(1);

        mvc.perform(post("/api/v1/ping/" + token)).andExpect(status().isOk());
        assertThat(active(id)).isZero();
        mvc.perform(post("/api/v1/ping/" + token + "/fail")).andExpect(status().isOk());
        assertThat(active(id)).isEqualTo(1);
    }

    @Test
    void heartbeatTokenIsPrivateAndUnknownOrPausedTokensAreRefused() throws Exception {
        UUID id = monitor("heartbeat", 3600, null);
        String token = (String) catalog.heartbeat(user.organizationId(), id).get("token");
        assertThat(catalog.get(user.organizationId(), id)).doesNotContainKey("heartbeatToken");
        db.update("update memberships set role='VIEWER' where user_id=?", user.id());
        var viewer = as(user.id(), user.organizationId(), Role.VIEWER);
        mvc.perform(get("/api/v1/services/" + id + "/heartbeat").with(user(viewer)))
                .andExpect(status().isForbidden());
        db.update("update memberships set role='ADMIN' where user_id=?", user.id());
        mvc.perform(get("/api/v1/ping/" + "x".repeat(43))).andExpect(status().isNotFound());
        catalog.pause(user, id, false);
        mvc.perform(get("/api/v1/ping/" + token)).andExpect(status().isNotFound());
        catalog.pause(user, id, true);
        assertThat(claim(id)).as("retomar dá um prazo novo").isEmpty();
    }

    @Test
    void failureThresholdControlsTheIncidentAndKeepsTheEvidence() {
        UUID quick = monitor("https://quick.example.com/", 60, 1);
        fail(quick);
        assertThat(active(quick)).isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "select evidence from incidents where service_id=?",
                                String.class,
                                quick))
                .isEqualTo("HTTP 500\nserver: nginx");
        assertThat(
                        db.queryForObject(
                                "select dns_ms+connect_ms+tls_ms+first_byte_ms from check_results where service_id=?",
                                Integer.class,
                                quick))
                .isEqualTo(10);
        UUID patient = monitor("https://patient.example.com/", 60, 4);
        for (int i = 0; i < 3; i++) fail(patient);
        assertThat(active(patient)).isZero();
        fail(patient);
        assertThat(active(patient)).isEqualTo(1);
    }

    @Test
    void checkNowBringsTheNextCheckForwardOnlyForActiveMonitorsOfTheTeam() {
        UUID id = monitor("tcp://mail.example.com:587", 3600, null);
        db.update(
                "update monitored_services set next_check_at=now()+interval '1 hour',last_check_at=now()-interval '1 minute' where id=?",
                id);
        assertThat(claim(id)).isEmpty();
        catalog.checkNow(user, id);
        assertThat(claim(id)).isPresent();
        var stranger = as(UUID.randomUUID(), UUID.randomUUID(), Role.ADMIN);
        assertThatThrownBy(() -> catalog.checkNow(stranger, id)).hasMessageContaining("404");
        catalog.pause(user, id, false);
        assertThatIllegalArgumentException().isThrownBy(() -> catalog.checkNow(user, id));
    }

    @Test
    void domainExpiryIsCheckedOnceADayAndWarnsOncePerMilestone() {
        UUID id = monitor("https://www.example.com/", 60, null);
        when(registry.find(anyString()))
                .thenReturn(
                        Optional.of(
                                new DomainRegistry.Registration(
                                        "example.com", Instant.now().plus(Duration.ofDays(10)))));
        domains.refresh();
        domains.refresh();
        assertThat(catalog.get(user.organizationId(), id).get("domainName"))
                .isEqualTo("example.com");
        assertThat(
                        db.queryForObject(
                                "select count(*) from notifications where user_id=? and title like 'Domínio%'",
                                Integer.class, user.id()))
                .isEqualTo(1);
    }

    @Test
    void oneOffCheckRefusesInternalAddresses() throws Exception {
        for (String target : List.of("localhost:5432", "http://10.0.0.1/", "heartbeat", ""))
            mvc.perform(
                            post("/api/v1/tools/check")
                                    .with(user(user))
                                    .with(csrf())
                                    .contentType("application/json")
                                    .content("{\"target\":\"" + target + "\"}"))
                    .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/tools/check").with(csrf())).andExpect(status().isUnauthorized());
    }
}
