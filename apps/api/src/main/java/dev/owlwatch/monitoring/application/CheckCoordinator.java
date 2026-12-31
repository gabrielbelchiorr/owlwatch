package dev.owlwatch.monitoring.application;

import dev.owlwatch.incidents.application.IncidentService;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.monitoring.infrastructure.SafeHttpProbe;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.OperationsChanged;
import org.springframework.context.ApplicationEventPublisher;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
public class CheckCoordinator {
    private final JdbcTemplate db;
    private final IncidentService incidents;
    private final NotificationService notifications;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public CheckCoordinator(
            JdbcTemplate db,
            IncidentService incidents,
            NotificationService notifications,
            Clock clock,
            ApplicationEventPublisher events) {
        this.db = db;
        this.incidents = incidents;
        this.notifications = notifications;
        this.clock = clock;
        this.events = events;
    }

    public record Task(
            UUID id,
            UUID org,
            UUID lease,
            Instant scheduled,
            String name,
            String endpoint,
            int timeout,
            int threshold,
            int expected,
            String content,
            boolean contentAbsent) {
        boolean heartbeat() {
            return SafeHttpProbe.HEARTBEAT.equals(endpoint);
        }
    }

    @Transactional
    public List<Task> claim(int limit) {
        if (limit < 1) return List.of();
        var rows =
                db.queryForList(
                        "select * from monitored_services where enabled and next_check_at<=now() and (endpoint<>'heartbeat' or last_check_at is not null) and (lease_until is null or lease_until<now()) order by next_check_at for update skip locked limit ?",
                        Math.min(limit, 8));
        var tasks = new ArrayList<Task>();
        for (var row : rows) {
            UUID lease = UUID.randomUUID();
            UUID id = (UUID) row.get("id");
            Instant scheduled = ((java.sql.Timestamp) row.get("next_check_at")).toInstant();
            db.update(
                    "update monitored_services set lease_token=?,lease_until=now()+interval '45 seconds',next_check_at=now()+make_interval(secs=>interval_seconds)+random()*interval '1 second' where id=?",
                    lease,
                    id);
            tasks.add(task(row, lease, scheduled));
        }
        return tasks;
    }

    private static Task task(Map<String, Object> row, UUID lease, Instant scheduled) {
        return new Task(
                (UUID) row.get("id"),
                (UUID) row.get("organization_id"),
                lease,
                scheduled,
                (String) row.get("name"),
                (String) row.get("endpoint"),
                ((Number) row.get("timeout_ms")).intValue(),
                ((Number) row.get("latency_threshold_ms")).intValue(),
                ((Number) row.get("expected_status")).intValue(),
                (String) row.get("expected_content"),
                "ABSENT".equals(row.get("content_mode")));
    }

    /**
     * Sinal recebido de uma tarefa agendada. O próximo prazo é o intervalo mais a tolerância; se
     * ele passar em silêncio, {@link #claim} encontra o serviço e o motor registra a ausência.
     *
     * @return falso se o token não existe ou o monitor está pausado
     */
    @Transactional
    public boolean heartbeat(String token, boolean success) {
        var rows =
                db.queryForList(
                        "select * from monitored_services where heartbeat_token=? and endpoint='heartbeat' and enabled for update",
                        token);
        if (rows.isEmpty()) return false;
        UUID lease = UUID.randomUUID();
        db.update(
                "update monitored_services set lease_token=?,lease_until=now()+interval '45 seconds',next_check_at=now()+make_interval(secs=>interval_seconds+grace_seconds) where id=?",
                lease,
                rows.getFirst().get("id"));
        complete(
                task(rows.getFirst(), lease, clock.instant()),
                success
                        ? new ProbeResult(null, null, "HEALTHY", null, null)
                        : ProbeResult.failure("HEARTBEAT_FAILED"));
        return true;
    }

    @Transactional
    public boolean complete(Task task, ProbeResult result) {
        var rows =
                db.queryForList(
                        "select * from monitored_services where id=? and organization_id=? and lease_token=? and lease_until>now() and enabled for update",
                        task.id(),
                        task.org(),
                        task.lease());
        if (rows.isEmpty()) return false;
        var row = rows.getFirst();
        int success = result.healthy() ? ((Number) row.get("successes")).intValue() + 1 : 0;
        // "degraded" conta checagens consecutivas NÃO saudáveis (lentas ou com falha). Antes cada
        // tipo zerava o outro e um serviço alternando falha/lentidão nunca abria incidente.
        int degraded = !result.healthy() ? ((Number) row.get("degraded")).intValue() + 1 : 0;
        int failure =
                !result.healthy() && !result.degraded()
                        ? ((Number) row.get("failures")).intValue() + 1
                        : 0;
        // Um heartbeat já é a confirmação da própria tarefa: um silêncio abre e um sinal encerra.
        int limit = task.heartbeat() ? 1 : ((Number) row.get("failure_threshold")).intValue();
        int recovery = task.heartbeat() ? 1 : 2;
        // Saudável com incidente automático ainda aberto: a recuperação só é confirmada no segundo
        // sucesso (IncidentService.transition). Até lá o serviço aparece "RECOVERING", e não "UP".
        String status =
                result.healthy()
                        ? (success < recovery && automaticIncidentActive(task)
                                ? "RECOVERING"
                                : "UP")
                        : failure >= limit
                                ? "DOWN"
                                : degraded >= limit ? "DEGRADED" : (String) row.get("status");
        Instant checked = clock.instant();
        boolean maintenance =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                "select exists(select 1 from service_windows where organization_id=? and service_id=? and kind='MAINTENANCE' and cancelled_at is null and starts_at<=now() and ends_at>now())",
                                Boolean.class,
                                task.org(),
                                task.id()));
        int added =
                db.update(
                        "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,http_status,latency_ms,outcome,error_code,certificate_expires_at,slo_eligible,dns_ms,connect_ms,tls_ms,first_byte_ms) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict(service_id,scheduled_at) do nothing",
                        UUID.randomUUID(),
                        task.org(),
                        task.id(),
                        Rows.time(task.scheduled()),
                        Rows.time(checked),
                        result.httpStatus(),
                        result.latencyMs(),
                        result.outcome(),
                        result.errorCode(),
                        result.certificateExpiresAt() == null
                                ? null
                                : Rows.time(result.certificateExpiresAt()),
                        !maintenance,
                        result.details().dnsMs(),
                        result.details().connectMs(),
                        result.details().tlsMs(),
                        result.details().firstByteMs());
        if (added == 0) {
            db.update(
                    "update monitored_services set lease_token=null,lease_until=null where id=? and lease_token=?",
                    task.id(),
                    task.lease());
            return false;
        }
        db.update(
                "update monitored_services set status=?,successes=?,degraded=?,failures=?,last_check_at=?,lease_token=null,lease_until=null where id=? and lease_token=?",
                status,
                success,
                degraded,
                failure,
                Rows.time(checked),
                task.id(),
                task.lease());
        incidents.transition(
                task.org(),
                task.id(),
                task.name(),
                status,
                failure >= limit,
                degraded >= limit,
                success >= recovery,
                cause(task, result));
        if (!result.details().evidence().isEmpty())
            db.update(
                    "update incidents set evidence=? where organization_id=? and service_id=? and status<>'RESOLVED' and source='AUTOMATIC' and evidence=''",
                    result.details().evidence(),
                    task.org(),
                    task.id());
        if (result.certificateExpiresAt() != null
                && result.certificateExpiresAt().isBefore(checked.plus(Duration.ofDays(14))))
            notifications.publish(
                    task.org(),
                    task.id(),
                    task.id() + ":certificate:" + checked.atOffset(ZoneOffset.UTC).toLocalDate(),
                    "WARNING",
                    "Certificado próximo de vencer: " + task.name(),
                    "Validade: " + result.certificateExpiresAt());
        events.publishEvent(new OperationsChanged(task.org()));
        return true;
    }

    /** O que a última checagem observou, em uma frase que cabe no alerta. */
    static String cause(Task task, ProbeResult result) {
        String code = result.errorCode() == null ? "" : result.errorCode();
        return "Última checagem: "
                + switch (code) {
                    case "" ->
                            "resposta em "
                                    + result.latencyMs()
                                    + " ms, acima do limite de "
                                    + task.threshold()
                                    + " ms";
                    case "HTTP_STATUS" ->
                            "HTTP " + result.httpStatus() + " (esperado " + task.expected() + ")";
                    case "TIMEOUT" -> "sem resposta em " + task.timeout() + " ms";
                    case "CONTENT_MISMATCH" -> "o conteúdo esperado não apareceu na resposta";
                    case "CONTENT_FORBIDDEN" ->
                            "a resposta trouxe um conteúdo que não deveria aparecer";
                    case "DNS_ERROR" -> "o endereço não foi encontrado no DNS";
                    case "CONNECTION_REFUSED" -> "o servidor recusou a conexão";
                    case "HEARTBEAT_MISSED" -> "a tarefa não deu sinal de vida no prazo";
                    case "HEARTBEAT_FAILED" -> "a tarefa avisou que falhou";
                    case "BODY_LIMIT" ->
                            "o conteúdo esperado não apareceu nos primeiros 32 KB da resposta";
                    case "TLS_ERROR" -> "falha na conexão segura (certificado ou TLS)";
                    case "DESTINATION_BLOCKED" -> "destino não permitido pela política de rede";
                    default -> "não foi possível conectar";
                }
                + ".";
    }

    private boolean automaticIncidentActive(Task task) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "select exists(select 1 from incidents where organization_id=? and service_id=? and status<>'RESOLVED' and source='AUTOMATIC')",
                        Boolean.class,
                        task.org(),
                        task.id()));
    }

    /**
     * Devolve um lease sem gravar resultado (falha interna do motor ou desligamento). A checagem
     * volta para a fila em poucos segundos em vez de esperar o intervalo inteiro.
     */
    @Transactional
    public void release(Task task) {
        db.update(
                "update monitored_services set lease_token=null,lease_until=null,next_check_at=least(next_check_at,now()+interval '5 seconds') where id=? and organization_id=? and lease_token=?",
                task.id(),
                task.org(),
                task.lease());
    }

    @Transactional
    public void reminders() {
        String hour = clock.instant().atOffset(ZoneOffset.UTC).toString().substring(0, 13);
        // Ignora quem já foi lembrado nesta hora: sem isso, com mais de 100 incidentes ativos os
        // mesmos ocupavam o lote a cada minuto. Serviço pausado não gera lembrete.
        var rows =
                db.queryForList(
                        "select i.id,i.organization_id,i.service_id,i.severity,s.name from incidents i join monitored_services s on s.id=i.service_id where i.status<>'RESOLVED' and s.enabled and i.opened_at<now()-interval '30 minutes' and not exists(select 1 from notifications n where n.organization_id=i.organization_id and n.event_key=i.id::text||':reminder:'||?) and not exists(select 1 from service_windows w where w.organization_id=i.organization_id and w.service_id=i.service_id and w.cancelled_at is null and w.starts_at<=now() and w.ends_at>now()) order by i.opened_at",
                        hour);
        for (var row : rows)
            notifications.publish(
                    (UUID) row.get("organization_id"),
                    (UUID) row.get("service_id"),
                    row.get("id") + ":reminder:" + hour,
                    (String) row.get("severity"),
                    "Incidente continua ativo: " + row.get("name"),
                    "Consulte a timeline e o responsável; esta mensagem é limitada a uma por hora.",
                    "/incidents/" + row.get("id"));
    }
}
