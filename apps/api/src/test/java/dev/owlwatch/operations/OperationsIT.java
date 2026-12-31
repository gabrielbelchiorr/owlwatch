package dev.owlwatch.operations;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.*;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.incidents.application.IncidentService;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.reporting.application.ReportingService;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "owlwatch.allowed-hosts=authorized.example")
@AutoConfigureMockMvc
class OperationsIT extends DatabaseTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired ServiceCatalog catalog;
    @Autowired CheckCoordinator coordinator;
    @Autowired IncidentService incidents;
    @Autowired NotificationService notifications;
    @Autowired ReportingService reporting;
    @Autowired MockMvc mvc;
    SessionUser user;
    UUID service;

    @BeforeEach
    void fixture() {
        db.update("update monitored_services set enabled=false");
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.test";
        db.update("insert into organizations(id,name) values (?,?)", org, "Operations Test");
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                id,
                "Operator",
                email,
                "dummy");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        user = new SessionUser(id, org, "Operator", email, Role.ADMIN, "dummy", true);
        service = (UUID) catalog.save(user, null, input()).get("id");
    }

    private ServiceCatalog.ServiceInput input() {
        return new ServiceCatalog.ServiceInput(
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
                null);
    }

    private CheckCoordinator.Task task() {
        db.update(
                "update monitored_services set next_check_at=now(),lease_until=null,lease_token=null where id=?",
                service);
        return coordinator.claim(8).stream()
                .filter(t -> t.id().equals(service))
                .findFirst()
                .orElseThrow();
    }

    private void result(ProbeResult r) {
        assertThat(coordinator.complete(task(), r)).isTrue();
    }

    private ProbeResult healthy() {
        return new ProbeResult(200, 50L, "HEALTHY", null, null);
    }

    @Test
    void opensOneIncidentEscalatesAndRecoversWithDurableNotifications() {
        for (int i = 0; i < 3; i++) result(new ProbeResult(200, 900L, "DEGRADED", null, null));
        UUID id =
                db.queryForObject(
                        "select id from incidents where service_id=?", UUID.class, service);
        assertThat(db.queryForObject("select severity from incidents where id=?", String.class, id))
                .isEqualTo("WARNING");
        for (int i = 0; i < 5; i++) result(ProbeResult.failure("TIMEOUT"));
        assertThat(
                        db.queryForObject(
                                "select count(*) from incidents where service_id=?",
                                Integer.class,
                                service))
                .isEqualTo(1);
        assertThat(db.queryForObject("select severity from incidents where id=?", String.class, id))
                .isEqualTo("CRITICAL");
        incidents.act(user, id, "ACKNOWLEDGE", null, null);
        assertThat(catalog.get(user.organizationId(), service).get("status")).isEqualTo("DOWN");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> incidents.act(user, id, "RESOLVE", "Ignore", null));
        result(healthy());
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("ACKNOWLEDGED");
        result(healthy());
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
        assertThat(
                        db.queryForObject(
                                "select count(*) from notifications where user_id=?",
                                Integer.class,
                                user.id()))
                .isEqualTo(3);
        incidents.act(user, id, "POSTMORTEM", "Causa: simulação; ação: validar timeout.", null);
        assertThat(
                        db.queryForObject(
                                "select postmortem from incidents where id=?", String.class, id))
                .contains("simulação");
    }

    @Test
    void leasesPreventDuplicateClaimsAndDiscardExpiredOrDisabledResults() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> coordinator.claim(8));
            var b = pool.submit(() -> coordinator.claim(8));
            assertThat(a.get().size() + b.get().size()).isEqualTo(1);
        }
        var old = task();
        db.update(
                "update monitored_services set lease_until=now()-interval '1 second' where id=?",
                service);
        assertThat(coordinator.complete(old, healthy())).isFalse();
        var current = task();
        catalog.pause(user, service, false);
        assertThat(coordinator.complete(current, healthy())).isFalse();
        assertThat(
                        db.queryForObject(
                                "select count(*) from check_results where service_id=?",
                                Integer.class,
                                service))
                .isZero();
    }

    @Test
    void concurrentCompletionHasOneResultAndOneIncident() throws Exception {
        result(ProbeResult.failure("HTTP_STATUS"));
        result(ProbeResult.failure("HTTP_STATUS"));
        var task = task();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a =
                    pool.submit(
                            () -> coordinator.complete(task, ProbeResult.failure("HTTP_STATUS")));
            var b =
                    pool.submit(
                            () -> coordinator.complete(task, ProbeResult.failure("HTTP_STATUS")));
            assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(true, false);
        }
        assertThat(
                        db.queryForObject(
                                "select count(*) from check_results where service_id=?",
                                Integer.class,
                                service))
                .isEqualTo(3);
        assertThat(
                        db.queryForObject(
                                "select count(*) from incidents where service_id=?",
                                Integer.class,
                                service))
                .isEqualTo(1);
    }

    @Test
    void maintenancePreservesChecksButSuppressesIncidentsAndSloSamples() {
        catalog.window(
                user,
                service,
                "MAINTENANCE",
                Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(90),
                "Release");
        for (int i = 0; i < 4; i++) result(ProbeResult.failure("HTTP_STATUS"));
        assertThat(
                        db.queryForObject(
                                "select count(*) from check_results where service_id=? and not slo_eligible",
                                Integer.class,
                                service))
                .isEqualTo(4);
        assertThat(
                        db.queryForObject(
                                "select count(*) from incidents where service_id=?",
                                Integer.class,
                                service))
                .isZero();
        assertThat(reporting.aggregate(user.organizationId(), service, 24).get("successRate"))
                .isNull();
    }

    @Test
    void silenceHasExpiryAndNotificationDeduplication() {
        catalog.window(
                user,
                service,
                "SILENCE",
                Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(60),
                "Investigação");
        notifications.publish(
                user.organizationId(), service, "same-event", "WARNING", "Issue", "Details");
        assertThat(
                        db.queryForObject(
                                "select count(*) from notifications where user_id=?",
                                Integer.class,
                                user.id()))
                .isZero();
        db.update(
                "update service_windows set starts_at=now()-interval '2 hours',ends_at=now()-interval '1 hour' where service_id=?",
                service);
        notifications.publish(
                user.organizationId(), service, "same-event", "WARNING", "Issue", "Details");
        notifications.publish(
                user.organizationId(), service, "same-event", "WARNING", "Issue", "Details");
        assertThat(
                        db.queryForObject(
                                "select count(*) from notifications where user_id=?",
                                Integer.class,
                                user.id()))
                .isEqualTo(1);
    }

    @Test
    void p95UsesRawSamplesAndStaleServiceBecomesUnknown() {
        for (long ms : List.of(100L, 200L, 300L))
            result(new ProbeResult(200, ms, "HEALTHY", null, null));
        var stats = reporting.aggregate(user.organizationId(), service, 24);
        assertThat(((Number) stats.get("p95")).doubleValue()).isEqualTo(290.0);
        assertThat(((Number) stats.get("successRate")).doubleValue()).isEqualTo(100.0);
        db.update(
                "update monitored_services set last_check_at=now()-interval '1 hour' where id=?",
                service);
        assertThat(catalog.get(user.organizationId(), service).get("status")).isEqualTo("UNKNOWN");
    }

    @Test
    void pulseIsChronologicalBoundedAndTenantScoped() {
        db.update(
                "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,latency_ms,outcome) select gen_random_uuid(),?,?,now()-g*interval '1 minute',now()-g*interval '1 minute',g,'HEALTHY' from generate_series(1,40) g",
                user.organizationId(),
                service);
        assertThat(catalog.pulse(user.organizationId()))
                .hasSize(32)
                .extracting(b -> ((Number) b.get("latencyMs")).intValue())
                .startsWith(32)
                .endsWith(1);
        assertThat(catalog.pulse(UUID.randomUUID())).isEmpty();
    }

    @Test
    void crossTenantReadAndViewerWritesAreDenied() throws Exception {
        UUID foreign = UUID.randomUUID();
        assertThatThrownBy(() -> catalog.get(foreign, service))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        db.update("update memberships set role='VIEWER' where user_id=?", user.id());
        var viewer =
                new SessionUser(
                        user.id(),
                        user.organizationId(),
                        user.displayName(),
                        user.email(),
                        Role.VIEWER,
                        "dummy",
                        true);
        mvc.perform(
                        post("/api/v1/services/" + service + "/enabled")
                                .with(user(viewer))
                                .with(csrf())
                                .contentType("application/json")
                                .content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void publicStatusNeverLeaksEndpointsOrRunbooks() throws Exception {
        db.update(
                "insert into public_pages(organization_id,slug,title,enabled) values (?,?,?,true)",
                user.organizationId(),
                "test-" + service,
                "Public status");
        mvc.perform(get("/api/v1/public/status/test-" + service))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.services[0].name").value("Payments"))
                .andExpect(jsonPath("$.services[0].endpoint").doesNotExist())
                .andExpect(jsonPath("$.services[0].runbook").doesNotExist());
    }

    @Test
    void cancellingFutureMaintenanceDoesNotSuppressLaterFailures() {
        var w =
                catalog.window(
                        user,
                        service,
                        "MAINTENANCE",
                        Instant.now().plusSeconds(30),
                        Instant.now().plusSeconds(3600),
                        "Future release");
        catalog.cancelWindow(user, service, (UUID) w.get("id"));
        db.update(
                "update service_windows set starts_at=now()-interval '1 minute' where service_id=?",
                service);
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        assertThat(
                        db.queryForObject(
                                "select count(*) from incidents where service_id=?",
                                Integer.class,
                                service))
                .isEqualTo(1);
    }

    @Autowired dev.owlwatch.reporting.infrastructure.EventStream stream;

    private static String waitFor(
            org.springframework.test.web.servlet.MvcResult result, String text) throws Exception {
        long deadline = System.currentTimeMillis() + 8000;
        String body = result.getResponse().getContentAsString();
        while (!body.contains(text) && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
            body = result.getResponse().getContentAsString();
        }
        return body;
    }

    @Test
    void eventStreamNotifiesOnlyTheOrganizationThatChanged() throws Exception {
        UUID otherOrg = UUID.randomUUID(), otherId = UUID.randomUUID();
        db.update("insert into organizations(id,name) values (?,?)", otherOrg, "Other Org");
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                otherId,
                "Other",
                otherId + "@example.test",
                "dummy");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                otherOrg,
                otherId);
        var other =
                new SessionUser(
                        otherId,
                        otherOrg,
                        "Other",
                        otherId + "@example.test",
                        Role.ADMIN,
                        "dummy",
                        true);
        var mine =
                mvc.perform(get("/api/v1/events").with(user(user)))
                        .andExpect(request().asyncStarted())
                        .andReturn();
        var theirs =
                mvc.perform(get("/api/v1/events").with(user(other)))
                        .andExpect(request().asyncStarted())
                        .andReturn();
        assertThat(waitFor(mine, "connected")).contains("ready");
        stream.onChange(new dev.owlwatch.shared.OperationsChanged(user.organizationId()));
        stream.dispatch();
        assertThat(waitFor(mine, "refresh")).contains("refresh");
        assertThat(theirs.getResponse().getContentAsString()).doesNotContain("refresh");
    }

    @Test
    void repeatedWindowCancellationIsAuditedOnce() {
        var w =
                catalog.window(
                        user,
                        service,
                        "SILENCE",
                        Instant.now(),
                        Instant.now().plusSeconds(3600),
                        "Alerta ruidoso");
        catalog.cancelWindow(user, service, (UUID) w.get("id"));
        catalog.cancelWindow(user, service, (UUID) w.get("id"));
        catalog.cancelWindow(user, service, UUID.randomUUID());
        assertThat(
                        db.queryForObject(
                                "select count(*) from audit_events where resource_id=? and action='WINDOW_CANCELLED'",
                                Integer.class,
                                service))
                .isEqualTo(1);
    }

    @Test
    void dashboardFiltersApplyToMetricsAndSeries() {
        result(healthy());
        var noData = (Map<?, ?>) reporting.dashboard(user.organizationId(), 24, "PRODUCTION", null);
        assertThat(((Number) ((Map<?, ?>) noData.get("metrics")).get("total")).intValue()).isZero();
        assertThat((List<?>) noData.get("series")).isEmpty();
        var yes = (Map<?, ?>) reporting.dashboard(user.organizationId(), 24, "STAGING", null);
        assertThat(((Number) ((Map<?, ?>) yes.get("metrics")).get("total")).intValue())
                .isEqualTo(1);
    }

    @Test
    void cannotAssignIncidentToForeignMember() {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        UUID id =
                db.queryForObject(
                        "select id from incidents where service_id=?", UUID.class, service);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> incidents.act(user, id, "ASSIGN", null, UUID.randomUUID()));
    }

    @Test
    void retentionConsolidatesBacklogBeforeDeletingAndPreservesHourlyHistory() {
        result(new ProbeResult(200, 100L, "HEALTHY", null, null));
        result(new ProbeResult(200, 300L, "HEALTHY", null, null));
        db.update(
                "update check_results set checked_at=date_trunc('hour',now()-interval '8 days')+interval '10 minutes' where service_id=?",
                service);
        reporting.retention();
        assertThat(
                        db.queryForObject(
                                "select count(*) from check_results where service_id=?",
                                Integer.class,
                                service))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "select total from hourly_metrics where service_id=?",
                                Long.class,
                                service))
                .isEqualTo(2);
        assertThat(
                        db.queryForObject(
                                "select latency_total from hourly_metrics where service_id=?",
                                Long.class,
                                service))
                .isEqualTo(400);
        reporting.retention();
        assertThat(
                        db.queryForObject(
                                "select total from hourly_metrics where service_id=?",
                                Long.class,
                                service))
                .isEqualTo(2);
    }

    @Test
    void csvExportIsTenantScopedAndDoesNotRequireWritePermission() throws Exception {
        result(healthy());
        db.update("update memberships set role='VIEWER' where user_id=?", user.id());
        var viewer =
                new SessionUser(
                        user.id(),
                        user.organizationId(),
                        user.displayName(),
                        user.email(),
                        Role.VIEWER,
                        "dummy",
                        true);
        mvc.perform(get("/api/v1/exports/services/" + service + "/checks.csv").with(user(viewer)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Truncated", "false"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("HEALTHY")));
        mvc.perform(
                        get("/api/v1/exports/services/" + UUID.randomUUID() + "/checks.csv")
                                .with(user(viewer)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/exports/services/" + service + "/checks.csv"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        get("/api/v1/exports/services/" + service + "/checks.csv?hours=169")
                                .with(user(viewer)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void incidentCsvNeutralizesFormulasAndHonorsStatusAndTenant() throws Exception {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        db.update("update incidents set title='=HYPERLINK(unsafe)' where service_id=?", service);
        mvc.perform(get("/api/v1/exports/incidents.csv?status=OPEN").with(user(user)))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.containsString(
                                                "\"'=HYPERLINK(unsafe)\"")));
        mvc.perform(get("/api/v1/exports/incidents.csv?status=RESOLVED").with(user(user)))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        "HYPERLINK"))));
        UUID otherOrg = UUID.randomUUID();
        db.update("insert into organizations(id,name) values (?,'Other tenant')", otherOrg);
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                otherOrg,
                user.id());
        var other =
                new SessionUser(
                        user.id(),
                        otherOrg,
                        user.displayName(),
                        user.email(),
                        Role.ADMIN,
                        "dummy",
                        true);
        mvc.perform(get("/api/v1/exports/incidents.csv").with(user(other)))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        "HYPERLINK"))));
        mvc.perform(get("/api/v1/exports/services/" + service + "/checks.csv").with(user(other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void csvExportSignalsItsHardLimitInsteadOfSilentlyDroppingRows() throws Exception {
        db.update(
                "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,http_status,latency_ms,outcome) select gen_random_uuid(),?,?,now()-g*interval '1 millisecond',now()-g*interval '1 millisecond',200,40,'HEALTHY' from generate_series(1,10001) g",
                user.organizationId(),
                service);
        mvc.perform(get("/api/v1/exports/services/" + service + "/checks.csv").with(user(user)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Truncated", "true"))
                .andExpect(header().string("X-Export-Limit", "10000"))
                .andExpect(content().string(org.hamcrest.Matchers.startsWith("\uFEFF")));
    }
}
