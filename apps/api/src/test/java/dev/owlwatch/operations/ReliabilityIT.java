package dev.owlwatch.operations;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.incidents.application.IncidentService;
import dev.owlwatch.monitoring.application.*;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.reporting.application.ReportingService;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Regressões da auditoria de 09/11: detecção, falsos positivos, ciclo de incidente e retenção. */
@SpringBootTest(properties = "owlwatch.allowed-hosts=authorized.example")
@AutoConfigureMockMvc
class ReliabilityIT extends DatabaseTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired ServiceCatalog catalog;
    @Autowired CheckCoordinator coordinator;
    @Autowired IncidentService incidents;
    @Autowired ReportingService reporting;
    @Autowired MockMvc mvc;
    SessionUser admin;
    UUID service;

    @BeforeEach
    void fixture() {
        db.update("update monitored_services set enabled=false");
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        String email = id + "@example.test";
        db.update("insert into organizations(id,name) values (?,?)", org, "Reliability Test");
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                id,
                "Ana Admin",
                email,
                "dummy");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        admin = new SessionUser(id, org, "Ana Admin", email, Role.ADMIN, "", true);
        service = (UUID) catalog.save(admin, null, input("Payments", "ok")).get("id");
    }

    private ServiceCatalog.ServiceInput input(String description, String content) {
        return new ServiceCatalog.ServiceInput(
                "Payments",
                description,
                "https://authorized.example/health",
                "STAGING",
                "Ops",
                "payments",
                "HIGH",
                30,
                2000,
                500,
                200,
                content,
                "Check logs",
                99,
                true,
                false,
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

    private static ProbeResult healthy() {
        return new ProbeResult(200, 50L, "HEALTHY", null, null);
    }

    private static ProbeResult slow() {
        return new ProbeResult(200, 900L, "DEGRADED", null, null);
    }

    private int count(String sql) {
        return db.queryForObject(sql, Integer.class, service);
    }

    @Test
    void alternatingFailureAndSlownessStillOpensAnIncident() {
        result(ProbeResult.failure("TIMEOUT"));
        result(slow());
        result(ProbeResult.failure("TIMEOUT"));
        assertThat(count("select count(*) from incidents where service_id=?")).isEqualTo(1);
        assertThat(catalog.get(admin.organizationId(), service).get("status"))
                .isEqualTo("DEGRADED");
        assertThat(
                        db.queryForObject(
                                "select severity from incidents where service_id=?",
                                String.class,
                                service))
                .isEqualTo("WARNING");
    }

    @Test
    void cosmeticEditKeepsTheFailureStreakButCheckChangesResetIt() {
        result(ProbeResult.failure("HTTP_STATUS"));
        result(ProbeResult.failure("HTTP_STATUS"));
        catalog.save(admin, service, input("Nova descrição", "ok"));
        result(ProbeResult.failure("HTTP_STATUS"));
        assertThat(count("select count(*) from incidents where service_id=?")).isEqualTo(1);

        UUID other = (UUID) catalog.save(admin, null, input("Outro", "ok")).get("id");
        db.update("update monitored_services set failures=2,degraded=2 where id=?", other);
        catalog.save(admin, other, input("Outro", "status\":\"ok"));
        assertThat(
                        db.queryForObject(
                                "select failures from monitored_services where id=?",
                                Integer.class,
                                other))
                .isZero();
    }

    @Test
    void internalProbeErrorsReleaseTheLeaseWithoutTouchingHistory() {
        var t = task();
        assertThat(ProbeResult.failure("CANCELLED").internal()).isTrue();
        assertThat(ProbeResult.failure("PROBE_CAPACITY").internal()).isTrue();
        assertThat(ProbeResult.failure("TIMEOUT").internal()).isFalse();
        coordinator.release(t);
        assertThat(count("select count(*) from check_results where service_id=?")).isZero();
        assertThat(
                        db.queryForObject(
                                "select lease_token is null and next_check_at<=now()+interval '5 seconds' from monitored_services where id=?",
                                Boolean.class,
                                service))
                .isTrue();
        // O lease devolvido não pode mais gravar resultado.
        assertThat(coordinator.complete(t, ProbeResult.failure("TIMEOUT"))).isFalse();
    }

    @Test
    void flappingReopensTheSameIncidentInsteadOfOpeningAnother() {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        result(healthy());
        result(healthy());
        UUID id =
                db.queryForObject(
                        "select id from incidents where service_id=?", UUID.class, service);
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        assertThat(count("select count(*) from incidents where service_id=?")).isEqualTo(1);
        assertThat(
                        db.queryForMap(
                                "select status,reopened_count,resolved_at from incidents where id=?",
                                id))
                .containsEntry("status", "OPEN")
                .containsEntry("reopened_count", 1)
                .containsEntry("resolved_at", null);
        assertThat(
                        db.queryForList(
                                "select event_type from incident_events where incident_id=? order by occurred_at,id",
                                String.class,
                                id))
                .containsSubsequence("OPENED", "RECOVERED", "REOPENED");
        // Fora da janela de 30 minutos, uma nova falha abre outro incidente.
        result(healthy());
        result(healthy());
        db.update("update incidents set resolved_at=now()-interval '2 hours' where id=?", id);
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        assertThat(count("select count(*) from incidents where service_id=?")).isEqualTo(2);
    }

    @Test
    void firstHealthyCheckWithOpenIncidentShowsRecoveringUntilConfirmed() {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        result(healthy());
        assertThat(catalog.get(admin.organizationId(), service).get("status"))
                .isEqualTo("RECOVERING");
        assertThat(
                        db.queryForObject(
                                "select status from incidents where service_id=?",
                                String.class,
                                service))
                .isEqualTo("OPEN");
        result(healthy());
        assertThat(catalog.get(admin.organizationId(), service).get("status")).isEqualTo("UP");
        assertThat(
                        db.queryForObject(
                                "select status from incidents where service_id=?",
                                String.class,
                                service))
                .isEqualTo("RESOLVED");
    }

    @Test
    void recoveringServiceCanBeResolvedManually() {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        result(healthy());
        UUID id =
                db.queryForObject(
                        "select id from incidents where service_id=?", UUID.class, service);
        incidents.act(admin, id, "RESOLVE", "Rollback aplicado e verificado.", null);
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
        assertThat(catalog.get(admin.organizationId(), service).get("status")).isEqualTo("UP");
    }

    @Test
    void manualIncidentIsNotClosedByHealthyChecksAndCannotBeDuplicated() {
        result(healthy());
        UUID id =
                (UUID)
                        incidents
                                .open(admin, service, "WARNING", "Clientes relatam lentidão", "")
                                .get("id");
        result(healthy());
        result(healthy());
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("OPEN");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> incidents.open(admin, service, "CRITICAL", "Outro", ""));
        incidents.act(admin, id, "RESOLVE", "Causa identificada e corrigida.", null);
        assertThat(db.queryForObject("select status from incidents where id=?", String.class, id))
                .isEqualTo("RESOLVED");
    }

    @Test
    void assignmentTimelineShowsTheNameInsteadOfAnIdentifier() {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        UUID id =
                db.queryForObject(
                        "select id from incidents where service_id=?", UUID.class, service);
        incidents.act(admin, id, "ASSIGN", null, admin.id());
        var detail = incidents.get(admin.organizationId(), id);
        assertThat(detail.get("assignedName")).isEqualTo("Ana Admin");
        assertThat(
                        db.queryForObject(
                                "select message from incident_events where incident_id=? and event_type='ASSIGN'",
                                String.class,
                                id))
                .contains("Ana Admin")
                .doesNotContain(admin.id().toString());
    }

    @Test
    void onlyAdminsDeleteServicesAndHistoryGoesWithThemButAuditStays() throws Exception {
        for (int i = 0; i < 3; i++) result(ProbeResult.failure("TIMEOUT"));
        // O filtro de sessão confere o papel no banco: o operador precisa ser um membro real.
        UUID operatorId = UUID.randomUUID();
        db.update(
                "insert into app_users(id,display_name,email,password_hash) values (?,?,?,?)",
                operatorId,
                "Olga Operadora",
                operatorId + "@example.test",
                "dummy");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'OPERATOR')",
                UUID.randomUUID(),
                admin.organizationId(),
                operatorId);
        var operator =
                new SessionUser(
                        operatorId,
                        admin.organizationId(),
                        "Olga Operadora",
                        operatorId + "@example.test",
                        Role.OPERATOR,
                        "",
                        true);
        mvc.perform(delete("/api/v1/services/" + service).with(user(operator)).with(csrf()))
                .andExpect(status().isForbidden());
        var foreign =
                new SessionUser(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "Foreign",
                        "foreign@example.test",
                        Role.ADMIN,
                        "",
                        true);
        assertThatThrownBy(() -> catalog.delete(foreign, service))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        mvc.perform(delete("/api/v1/services/" + service).with(user(admin)).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(count("select count(*) from monitored_services where id=?")).isZero();
        assertThat(count("select count(*) from check_results where service_id=?")).isZero();
        assertThat(count("select count(*) from incidents where service_id=?")).isZero();
        assertThat(
                        count(
                                "select count(*) from audit_events where resource_id=? and action='SERVICE_DELETED'"))
                .isEqualTo(1);
    }

    @Test
    void retentionKeepsUpWithBacklogLargerThanOneBatch() {
        int backlog = ReportingService.RETENTION_BATCH * 2 + 123;
        db.update(
                "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,http_status,latency_ms,outcome) select gen_random_uuid(),?,?,date_trunc('hour',now()-interval '8 days')+g*interval '100 milliseconds',date_trunc('hour',now()-interval '8 days')+g*interval '100 milliseconds',200,80,'HEALTHY' from generate_series(1,?) g",
                admin.organizationId(),
                service,
                backlog);
        reporting.retention();
        assertThat(count("select count(*) from check_results where service_id=?")).isZero();
        assertThat(
                        db.queryForObject(
                                "select sum(total) from hourly_metrics where service_id=?",
                                Long.class,
                                service))
                .isEqualTo(backlog);
    }

    private void hour(String ago, int total, int healthy) {
        db.update(
                "insert into hourly_metrics(organization_id,service_id,hour,total,healthy,failures,latency_total,latency_count,latency_buckets) values (?,?,date_trunc('hour',now()-cast(? as interval)),?,?,?,0,0,'[0,0,0,0,0]'::jsonb)",
                admin.organizationId(),
                service,
                ago,
                total,
                healthy,
                total - healthy);
    }

    @Test
    @SuppressWarnings("unchecked")
    void availabilityAggregatesDailyFromHourlyMetricsWithinThePeriod() {
        hour("1 day", 100, 99);
        hour("1 day 2 hours", 100, 100);
        hour("40 days", 50, 25);
        var month = reporting.availability(admin.organizationId(), service, 30);
        assertThat(month).containsEntry("total", 200L).containsEntry("healthy", 199L);
        assertThat((Double) month.get("successRate")).isCloseTo(99.5, within(0.001));
        assertThat((List<Map<String, Object>>) month.get("daily"))
                .allSatisfy(
                        d -> assertThat(d.get("day").toString()).matches("\\d{4}-\\d{2}-\\d{2}"));
        var quarter = reporting.availability(admin.organizationId(), service, 90);
        assertThat(quarter).containsEntry("total", 250L).containsEntry("healthy", 224L);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reporting.availability(admin.organizationId(), service, 7));
        assertThat(reporting.availability(admin.organizationId(), service, 30)).containsKey("from");
    }

    @Test
    void availabilityIsTenantScoped() {
        hour("1 day", 10, 10);
        assertThatThrownBy(() -> reporting.availability(UUID.randomUUID(), service, 30))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
