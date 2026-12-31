package dev.owlwatch.monitoring.application;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.infrastructure.SafeHttpProbe;
import dev.owlwatch.shared.OperationsChanged;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.context.ApplicationEventPublisher;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

@Service
public class ServiceCatalog {
    private final JdbcTemplate db;
    private final SafeHttpProbe probe;
    private final AuditService audit;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public ServiceCatalog(
            JdbcTemplate db,
            SafeHttpProbe probe,
            AuditService audit,
            Clock clock,
            ApplicationEventPublisher events) {
        this.db = db;
        this.probe = probe;
        this.audit = audit;
        this.clock = clock;
        this.events = events;
    }

    public record ServiceInput(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 2048) String endpoint,
            @NotBlank @Pattern(regexp = "PRODUCTION|STAGING|DEVELOPMENT") String environment,
            @Size(max = 100) String ownerName,
            @Size(max = 250) String tags,
            @Pattern(regexp = "LOW|MEDIUM|HIGH") String criticality,
            @Min(5) @Max(2678400) int intervalSeconds,
            @Min(500) @Max(10000) int timeoutMs,
            @Min(1) @Max(10000) int latencyThresholdMs,
            @Min(100) @Max(599) int expectedStatus,
            @Size(max = 200) String expectedContent,
            @Size(max = 10000) String runbook,
            @DecimalMin("90") @DecimalMax("99.99") double sloTarget,
            boolean enabled,
            boolean publicVisible,
            @Pattern(regexp = "CONTAINS|ABSENT") String contentMode,
            @Min(1) @Max(10) Integer failureThreshold,
            @Min(0) @Max(86400) Integer graceSeconds) {
        boolean heartbeat() {
            return SafeHttpProbe.HEARTBEAT.equals(endpoint);
        }
    }

    public List<Map<String, Object>> list(UUID org, String environment, String status) {
        var rows =
                db.query(
                        "select * from monitored_services where organization_id=? order by created_at,id limit 100",
                        Rows.MAP,
                        org);
        return rows.stream()
                .map(this::effective)
                .filter(s ->
                        environment == null
                                || environment.isEmpty()
                                || environment.equals(s.get("environment")))
                .filter(s -> status == null || status.isEmpty() || status.equals(s.get("status")))
                .toList();
    }

    public Map<String, Object> get(UUID org, UUID id) {
        var rows =
                db.query(
                        "select * from monitored_services where organization_id=? and id=?",
                        Rows.MAP,
                        org,
                        id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return effective(rows.getFirst());
    }

    public Map<String, Object> effective(Map<String, Object> row) {
        row.remove("leaseToken");
        row.remove("leaseUntil");
        row.remove("organizationId");
        row.remove("heartbeatToken");
        if (Boolean.FALSE.equals(row.get("enabled"))) row.put("status", "PAUSED");
        else if (row.get("lastCheckAt") == null
                || ((Instant) row.get("lastCheckAt"))
                        .isBefore(
                                clock.instant()
                                        .minusSeconds(
                                                ((Number) row.get("intervalSeconds")).longValue()
                                                        * 3))) row.put("status", "UNKNOWN");
        return row;
    }

    @Transactional
    public Map<String, Object> save(SessionUser user, UUID id, ServiceInput input) {
        probe.validate(input.endpoint());
        if (input.intervalSeconds() < 30
                && !(probe.demoEnabled() && input.endpoint().equals("demo:checkout")))
            throw new RuleViolation("Intervalo mínimo: 30 segundos.");
        if (!input.heartbeat() && input.intervalSeconds() > 3600)
            throw new RuleViolation("Intervalo máximo: 1 hora.");
        if (input.latencyThresholdMs() >= input.timeoutMs())
            throw new RuleViolation("Limite de latência deve ser menor que o timeout.");
        db.queryForObject(
                "select id from organizations where id=? for update",
                UUID.class,
                user.organizationId());
        boolean checkChanged = true;
        if (id == null) {
            if (db.queryForObject(
                            "select count(*) from monitored_services where organization_id=?",
                            Long.class,
                            user.organizationId())
                    >= 100) throw new RuleViolation("Limite de 100 serviços atingido.");
            id = UUID.randomUUID();
            db.update(
                    "insert into monitored_services(id,organization_id,name,endpoint,environment,criticality,interval_seconds,timeout_ms,latency_threshold_ms,expected_status) values (?,?,?,?,?,?,?,?,?,?)",
                    id,
                    user.organizationId(),
                    input.name().strip(),
                    input.endpoint(),
                    input.environment(),
                    clean(input.criticality()).isEmpty() ? "MEDIUM" : input.criticality(),
                    input.intervalSeconds(),
                    input.timeoutMs(),
                    input.latencyThresholdMs(),
                    input.expectedStatus());
        } else checkChanged = checkDefinitionChanged(get(user.organizationId(), id), input);
        // Só uma mudança no que a checagem mede invalida a sequência atual. Editar descrição,
        // tags ou runbook não pode zerar uma sequência de falhas em andamento.
        if (input.heartbeat())
            db.update(
                    "update monitored_services set heartbeat_token=coalesce(heartbeat_token,?) where organization_id=? and id=?",
                    dev.owlwatch.identity.application.MfaService.randomToken(),
                    user.organizationId(),
                    id);
        String reset =
                checkChanged
                        ? ",lease_token=null,lease_until=null,next_check_at=now(),status='UNKNOWN',failures=0,degraded=0,successes=0,domain_name=null,domain_expires_at=null,domain_checked_at=null"
                        : ",next_check_at=case when enabled then least(next_check_at,now()+make_interval(secs=>?)) else now() end";
        var args =
                new ArrayList<Object>(
                        List.of(
                                input.name().strip(),
                                clean(input.description()),
                                input.endpoint(),
                                input.environment(),
                                clean(input.ownerName()),
                                clean(input.tags()),
                                clean(input.criticality()).isEmpty()
                                        ? "MEDIUM"
                                        : input.criticality(),
                                input.intervalSeconds(),
                                input.timeoutMs(),
                                input.latencyThresholdMs(),
                                input.expectedStatus(),
                                clean(input.expectedContent()),
                                clean(input.runbook()),
                                input.sloTarget(),
                                input.enabled(),
                                input.publicVisible(),
                                clean(input.contentMode()).isEmpty()
                                        ? "CONTAINS"
                                        : input.contentMode(),
                                input.failureThreshold() == null ? 3 : input.failureThreshold(),
                                input.graceSeconds() == null ? 300 : input.graceSeconds()));
        if (!checkChanged) args.add(input.intervalSeconds());
        args.add(user.organizationId());
        args.add(id);
        db.update(
                "update monitored_services set name=?,description=?,endpoint=?,environment=?,owner_name=?,tags=?,criticality=?,interval_seconds=?,timeout_ms=?,latency_threshold_ms=?,expected_status=?,expected_content=?,runbook=?,slo_target=?,enabled=?,public_visible=?,content_mode=?,failure_threshold=?,grace_seconds=?"
                        + reset
                        + " where organization_id=? and id=?",
                args.toArray());
        awaitHeartbeat(id);
        audit.record(user.organizationId(), user.id(), "SERVICE_SAVED", id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
        return get(user.organizationId(), id);
    }

    static boolean checkDefinitionChanged(Map<String, Object> current, ServiceInput input) {
        return !Objects.equals(current.get("endpoint"), input.endpoint())
                || ((Number) current.get("timeoutMs")).intValue() != input.timeoutMs()
                || ((Number) current.get("latencyThresholdMs")).intValue()
                        != input.latencyThresholdMs()
                || ((Number) current.get("expectedStatus")).intValue() != input.expectedStatus()
                || !Objects.equals(current.get("expectedContent"), clean(input.expectedContent()))
                || "ABSENT".equals(current.get("contentMode"))
                        != "ABSENT".equals(input.contentMode());
    }

    /** Criar, editar ou retomar um heartbeat dá um prazo novo à tarefa, em vez de cobrá-la já. */
    private void awaitHeartbeat(UUID id) {
        db.update(
                "update monitored_services set next_check_at=now()+make_interval(secs=>interval_seconds+grace_seconds) where id=? and endpoint='heartbeat'",
                id);
    }

    public Map<String, Object> heartbeat(UUID org, UUID id) {
        var tokens =
                db.queryForList(
                        "select heartbeat_token from monitored_services where organization_id=? and id=? and endpoint='heartbeat'",
                        String.class,
                        org,
                        id);
        if (tokens.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return Map.of("token", tokens.getFirst());
    }

    /** Antecipa a próxima checagem; o motor a executa em cerca de um segundo. */
    @Transactional
    public void checkNow(SessionUser user, UUID id) {
        var service = get(user.organizationId(), id);
        if (SafeHttpProbe.HEARTBEAT.equals(service.get("endpoint")))
            throw new RuleViolation(
                    "Este monitor espera o sinal da sua tarefa; não há o que checar.");
        if (Boolean.FALSE.equals(service.get("enabled")))
            throw new RuleViolation("Retome o monitoramento antes de verificar.");
        db.update(
                "update monitored_services set next_check_at=now() where organization_id=? and id=? and (last_check_at is null or last_check_at<now()-interval '5 seconds')",
                user.organizationId(),
                id);
    }

    /**
     * Exclusão definitiva com o histórico do serviço. Executa em uma transação com lock do serviço
     * (mesma ordem do motor: serviço, depois incidentes), na ordem inversa das chaves estrangeiras.
     * Os registros de auditoria são preservados.
     */
    @Transactional
    public void delete(SessionUser user, UUID id) {
        var locked =
                db.queryForList(
                        "select name from monitored_services where organization_id=? and id=? for update",
                        user.organizationId(),
                        id);
        if (locked.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        UUID org = user.organizationId();
        db.update(
                "delete from incident_events where organization_id=? and incident_id in (select id from incidents where organization_id=? and service_id=?)",
                org,
                org,
                id);
        for (String table :
                List.of(
                        "incidents",
                        "check_results",
                        "hourly_metrics",
                        "service_windows",
                        "service_annotations"))
            db.update(
                    "delete from " + table + " where organization_id=? and service_id=?", org, id);
        db.update("delete from monitored_services where organization_id=? and id=?", org, id);
        audit.record(org, user.id(), "SERVICE_DELETED", id);
        events.publishEvent(new OperationsChanged(org));
    }

    @Transactional
    public void pause(SessionUser user, UUID id, boolean enabled) {
        get(user.organizationId(), id);
        db.update(
                "update monitored_services set enabled=?,lease_token=null,lease_until=null,next_check_at=now() where organization_id=? and id=?",
                enabled,
                user.organizationId(),
                id);
        awaitHeartbeat(id);
        audit.record(
                user.organizationId(),
                user.id(),
                enabled ? "SERVICE_RESUMED" : "SERVICE_PAUSED",
                id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    /** Últimas checagens de todos os serviços em uma consulta, da mais antiga à mais nova. */
    public List<Map<String, Object>> pulse(UUID org) {
        return db.query(
                "select c.service_id,c.checked_at,c.latency_ms,c.outcome from monitored_services s cross join lateral (select service_id,checked_at,latency_ms,outcome from check_results where organization_id=s.organization_id and service_id=s.id and checked_at>=? order by checked_at desc limit 32) c where s.organization_id=? order by c.service_id,c.checked_at",
                Rows.MAP,
                Rows.time(clock.instant().minus(java.time.Duration.ofHours(24))),
                org);
    }

    public List<Map<String, Object>> history(UUID org, UUID id, int hours, int page) {
        get(org, id);
        if (hours < 1 || hours > 168 || page < 0 || page > 10000)
            throw new RuleViolation("Período inválido.");
        return db.query(
                "select id,scheduled_at,checked_at,http_status,latency_ms,outcome,error_code,certificate_expires_at,dns_ms,connect_ms,tls_ms,first_byte_ms from check_results where organization_id=? and service_id=? and checked_at>=? order by checked_at desc,id desc limit 100 offset ?",
                Rows.MAP,
                org,
                id,
                Rows.time(clock.instant().minusSeconds(hours * 3600L)),
                page * 100);
    }

    @Transactional
    public Map<String, Object> window(
            SessionUser user, UUID id, String kind, Instant start, Instant end, String reason) {
        get(user.organizationId(), id);
        if (kind == null
                || start == null
                || end == null
                || !Set.of("MAINTENANCE", "SILENCE").contains(kind)
                || !end.isAfter(start)
                || !end.isAfter(clock.instant())
                || Duration.between(start, end).toDays() > 7
                || reason == null
                || reason.isBlank()
                || reason.length() > 500)
            throw new RuleViolation("Janela inválida (máximo sete dias).");
        UUID window = UUID.randomUUID();
        db.update(
                "insert into service_windows(id,organization_id,service_id,kind,starts_at,ends_at,reason,actor_id) values (?,?,?,?,?,?,?,?)",
                window,
                user.organizationId(),
                id,
                kind,
                Rows.time(start),
                Rows.time(end),
                reason,
                user.id());
        audit.record(user.organizationId(), user.id(), "WINDOW_" + kind, id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
        return Map.of("id", window);
    }

    public List<Map<String, Object>> windows(UUID org, UUID id) {
        get(org, id);
        return db.query(
                "select * from service_windows where organization_id=? and service_id=? and ends_at>now()-interval '7 days' order by starts_at desc limit 100",
                Rows.MAP,
                org,
                id);
    }

    @Transactional
    public void cancelWindow(SessionUser user, UUID service, UUID window) {
        get(user.organizationId(), service);
        int cancelled =
                db.update(
                        "update service_windows set cancelled_at=now() where organization_id=? and service_id=? and id=? and cancelled_at is null",
                        user.organizationId(),
                        service,
                        window);
        // Idempotente: repetir o cancelamento (ou um id de outra janela) não gera auditoria falsa.
        if (cancelled == 0) return;
        audit.record(user.organizationId(), user.id(), "WINDOW_CANCELLED", service);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    public List<Map<String, Object>> annotations(UUID org, UUID id) {
        get(org, id);
        return db.query(
                "select id,kind,message,version,occurred_at from service_annotations where organization_id=? and service_id=? order by occurred_at desc limit 100",
                Rows.MAP,
                org,
                id);
    }

    @Transactional
    public void annotate(SessionUser user, UUID id, String kind, String message) {
        get(user.organizationId(), id);
        if (kind == null
                || !Set.of("DEPLOY", "CHANGE", "NOTE").contains(kind)
                || message == null
                || message.isBlank()
                || message.length() > 1000) throw new RuleViolation("Anotação inválida.");
        db.update(
                "insert into service_annotations(id,organization_id,service_id,actor_id,kind,message) values (?,?,?,?,?,?)",
                UUID.randomUUID(),
                user.organizationId(),
                id,
                user.id(),
                kind,
                message);
        audit.record(user.organizationId(), user.id(), "SERVICE_ANNOTATED", id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
