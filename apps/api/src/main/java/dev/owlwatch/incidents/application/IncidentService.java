package dev.owlwatch.incidents.application;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.changes.application.ChangeLog;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.OperationsChanged;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Service
public class IncidentService {
    /** Uma nova falha até este tempo após a recuperação reabre o mesmo incidente (flapping). */
    static final String REOPEN_WINDOW = "30 minutes";

    private final JdbcTemplate db;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ChangeLog changes;

    public IncidentService(
            JdbcTemplate db,
            NotificationService notifications,
            AuditService audit,
            ApplicationEventPublisher events,
            ChangeLog changes) {
        this.db = db;
        this.notifications = notifications;
        this.audit = audit;
        this.events = events;
        this.changes = changes;
    }

    /** Chamado dentro da transação que detém o lock do serviço. */
    @Transactional
    public void transition(
            UUID org,
            UUID service,
            String name,
            String status,
            int failures,
            int degraded,
            int successes,
            String cause) {
        var active =
                db.queryForList(
                        "select * from incidents where organization_id=? and service_id=? and status<>'RESOLVED' for update",
                        org,
                        service);
        boolean maintenance =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                "select exists(select 1 from service_windows where organization_id=? and service_id=? and kind='MAINTENANCE' and cancelled_at is null and starts_at<=now() and ends_at>now())",
                                Boolean.class,
                                org,
                                service));
        if (active.isEmpty() && !maintenance && (failures >= 3 || degraded >= 3)) {
            String severity = failures >= 3 ? "CRITICAL" : "WARNING";
            String deploy = changes.recentDeployHint(org, service);
            if (reopen(org, service, name, severity, cause + deploy)) return;
            UUID id = UUID.randomUUID();
            db.update(
                    "insert into incidents(id,organization_id,service_id,status,severity,title) values (?,?,?,'OPEN',?,?)",
                    id,
                    org,
                    service,
                    severity,
                    "Falha em " + name);
            event(
                    org,
                    id,
                    null,
                    "OPENED",
                    "Incidente detectado automaticamente. " + cause + deploy);
            notifications.publish(
                    org,
                    service,
                    id + ":open",
                    severity,
                    "Incidente: " + name,
                    cause + deploy + " Consulte o histórico e o runbook.",
                    link(id));
        } else if (!active.isEmpty()) {
            var incident = active.getFirst();
            UUID id = (UUID) incident.get("id");
            boolean manual = "MANUAL".equals(incident.get("source"));
            if (successes >= 2 && !manual) {
                db.update(
                        "update incidents set status='RESOLVED',resolved_at=now(),resolution_note='Recuperação automática: dois sucessos consecutivos.' where id=?",
                        id);
                event(
                        org,
                        id,
                        null,
                        "RECOVERED",
                        "Recuperação confirmada por duas checagens saudáveis.");
                notifications.publish(
                        org,
                        service,
                        id + ":recovered:" + incident.get("reopened_count"),
                        "RECOVERED",
                        "Recuperado: " + name,
                        "Serviço voltou a responder dentro dos limites.",
                        link(id));
            } else if (failures >= 3 && !"CRITICAL".equals(incident.get("severity"))) {
                db.update("update incidents set severity='CRITICAL' where id=?", id);
                event(
                        org,
                        id,
                        null,
                        "ESCALATED",
                        "Indisponibilidade persistente; severidade elevada. " + cause);
                notifications.publish(
                        org,
                        service,
                        id + ":escalated",
                        "CRITICAL",
                        "Escalonado: " + name,
                        "O mesmo incidente passou de degradação para indisponibilidade. " + cause,
                        link(id));
            }
        }
    }

    /**
     * Reabre o incidente automático resolvido há pouco em vez de abrir outro: um serviço oscilando
     * gera um incidente com histórico contínuo, e não uma sequência de incidentes curtos.
     */
    private boolean reopen(UUID org, UUID service, String name, String severity, String cause) {
        var recent =
                db.queryForList(
                        "select id,severity,reopened_count from incidents where organization_id=? and service_id=? and status='RESOLVED' and source='AUTOMATIC' and postmortem='' and resolved_at>now()-interval '"
                                + REOPEN_WINDOW
                                + "' order by resolved_at desc limit 1 for update",
                        org,
                        service);
        if (recent.isEmpty()) return false;
        var incident = recent.getFirst();
        UUID id = (UUID) incident.get("id");
        int count = ((Number) incident.get("reopened_count")).intValue() + 1;
        String effective = "CRITICAL".equals(incident.get("severity")) ? "CRITICAL" : severity;
        db.update(
                "update incidents set status='OPEN',resolved_at=null,resolution_note='',acknowledged_at=null,acknowledged_by=null,severity=?,reopened_count=? where id=?",
                effective,
                count,
                id);
        event(
                org,
                id,
                null,
                "REOPENED",
                "Nova falha logo após a recuperação; incidente reaberto ("
                        + count
                        + "ª vez). "
                        + cause);
        notifications.publish(
                org,
                service,
                id + ":reopened:" + count,
                effective,
                "Reaberto: " + name,
                "O serviço voltou a falhar pouco depois da recuperação. " + cause,
                link(id));
        return true;
    }

    /** Abertura manual: problema relatado por pessoas, mesmo que as checagens estejam saudáveis. */
    @Transactional
    public Map<String, Object> open(
            SessionUser user, UUID service, String severity, String title, String message) {
        if (severity == null || !Set.of("WARNING", "CRITICAL").contains(severity))
            throw new RuleViolation("Severidade inválida.");
        String cleanTitle = title == null ? "" : title.strip();
        String text = message == null ? "" : message.strip();
        if (cleanTitle.isEmpty() || cleanTitle.length() > 200 || text.length() > 10000)
            throw new RuleViolation("Informe um título de até 200 caracteres.");
        var services =
                db.queryForList(
                        "select name from monitored_services where organization_id=? and id=? for update",
                        user.organizationId(),
                        service);
        if (services.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select exists(select 1 from incidents where organization_id=? and service_id=? and status<>'RESOLVED')",
                        Boolean.class,
                        user.organizationId(),
                        service)))
            throw new RuleViolation(
                    "Já existe um incidente ativo para este serviço; registre a ação nele.");
        UUID id = UUID.randomUUID();
        db.update(
                "insert into incidents(id,organization_id,service_id,status,severity,title,source) values (?,?,?,'OPEN',?,?,'MANUAL')",
                id,
                user.organizationId(),
                service,
                severity,
                cleanTitle);
        event(
                user.organizationId(),
                id,
                user.id(),
                "OPENED",
                text.isEmpty() ? "Incidente aberto manualmente." : text);
        notifications.publish(
                user.organizationId(),
                service,
                id + ":open",
                severity,
                "Incidente: " + cleanTitle,
                "Aberto manualmente por " + user.displayName() + ".",
                link(id));
        audit.record(user.organizationId(), user.id(), "INCIDENT_OPENED", id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
        return Map.of("id", id);
    }

    public Object list(UUID org, String status, int page) {
        if (page < 0 || page > 10000) throw new RuleViolation("Página inválida.");
        return db.query(
                "select i.*,s.name as service_name from incidents i join monitored_services s on s.id=i.service_id where i.organization_id=? and (?='' or i.status=?) order by i.opened_at desc,i.id desc limit 50 offset ?",
                Rows.MAP,
                org,
                status == null ? "" : status,
                status == null ? "" : status,
                page * 50);
    }

    public Map<String, Object> get(UUID org, UUID id) {
        var rows =
                db.query(
                        "select i.*,s.name as service_name,s.runbook,u.display_name as assigned_name from incidents i join monitored_services s on s.id=i.service_id left join app_users u on u.id=i.assigned_to where i.organization_id=? and i.id=?",
                        Rows.MAP,
                        org,
                        id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var result = rows.getFirst();
        result.put(
                "events",
                db.query(
                        "select e.id,e.actor_id,u.display_name as actor_name,e.event_type,e.message,e.occurred_at from incident_events e left join app_users u on u.id=e.actor_id where e.organization_id=? and e.incident_id=? order by e.occurred_at,e.id limit 500",
                        Rows.MAP,
                        org,
                        id));
        result.put(
                "recentChanges",
                changes.before(
                        org,
                        (UUID) result.get("serviceId"),
                        (java.time.Instant) result.get("openedAt")));
        return result;
    }

    private static String link(UUID incident) {
        return "/incidents/" + incident;
    }

    @Transactional
    public void act(SessionUser user, UUID id, String action, String message, UUID assignee) {
        // Mesma ordem de locks do motor: serviço, depois incidente.
        var initial = get(user.organizationId(), id);
        UUID service = (UUID) initial.get("serviceId");
        db.queryForObject(
                "select id from monitored_services where organization_id=? and id=? for update",
                UUID.class,
                user.organizationId(),
                service);
        var rows =
                db.queryForList(
                        "select * from incidents where organization_id=? and id=? for update",
                        user.organizationId(),
                        id);
        var incident = rows.getFirst();
        String text = message == null ? "" : message.strip();
        if (text.length() > 10000) throw new RuleViolation("Texto muito longo.");
        if (action == null) throw new RuleViolation("Ação obrigatória.");
        switch (action) {
            case "ACKNOWLEDGE" -> {
                if (!"OPEN".equals(incident.get("status")))
                    throw new RuleViolation("Incidente já reconhecido ou resolvido.");
                db.update(
                        "update incidents set status='ACKNOWLEDGED',acknowledged_at=now(),acknowledged_by=? where id=?",
                        user.id(),
                        id);
                text = "Incidente reconhecido.";
            }
            case "ASSIGN" -> {
                var names =
                        assignee == null
                                ? List.<String>of()
                                : db.queryForList(
                                        "select u.display_name from memberships m join app_users u on u.id=m.user_id where m.organization_id=? and m.user_id=? and m.role in ('ADMIN','OPERATOR') and u.enabled",
                                        String.class,
                                        user.organizationId(),
                                        assignee);
                if (names.isEmpty())
                    throw new RuleViolation("Responsável deve ser operador desta organização.");
                db.update("update incidents set assigned_to=? where id=?", assignee, id);
                text = "Responsável atribuído: " + names.getFirst() + ".";
            }
            case "COMMENT" -> {
                if (text.isBlank()) throw new RuleViolation("Comentário obrigatório.");
            }
            case "POSTMORTEM" -> {
                if (!"RESOLVED".equals(incident.get("status")) || text.isBlank())
                    throw new RuleViolation("Revisão requer incidente resolvido e conteúdo.");
                db.update("update incidents set postmortem=? where id=?", text, id);
            }
            case "RESOLVE" -> {
                var state =
                        db.queryForMap(
                                "select name,status,successes,enabled,last_check_at>now()-make_interval(secs=>interval_seconds*3) as recent from monitored_services where id=?",
                                service);
                if ("RESOLVED".equals(incident.get("status")))
                    throw new RuleViolation("Este incidente já foi resolvido.");
                if (text.isBlank())
                    throw new RuleViolation("Descreva como o incidente foi resolvido.");
                // A checagem só comprova a recuperação do que ela mesma detectou. Um incidente
                // manual, ou de um serviço pausado, ficaria aberto para sempre com essa exigência.
                boolean provable =
                        !"MANUAL".equals(incident.get("source"))
                                && Boolean.TRUE.equals(state.get("enabled"));
                boolean healthy =
                        Boolean.TRUE.equals(state.get("recent"))
                                && Set.of("UP", "RECOVERING").contains(state.get("status"))
                                && ((Number) state.get("successes")).intValue() >= 1;
                if (provable && !healthy)
                    throw new RuleViolation(
                            "O serviço ainda não teve uma checagem saudável recente. Aguarde a recuperação ou pause o monitoramento para encerrar.");
                db.update(
                        "update incidents set status='RESOLVED',resolved_at=now(),resolution_note=? where id=?",
                        text,
                        id);
                db.update(
                        "update monitored_services set status='UP' where id=? and status='RECOVERING'",
                        service);
                notifications.publish(
                        user.organizationId(),
                        service,
                        id + ":manual-resolved:" + incident.get("reopened_count"),
                        "RECOVERED",
                        "Resolvido: " + state.get("name"),
                        text,
                        link(id));
            }
            default -> throw new RuleViolation("Ação inválida.");
        }
        event(user.organizationId(), id, user.id(), action, text);
        audit.record(user.organizationId(), user.id(), "INCIDENT_" + action, id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    private void event(UUID org, UUID id, UUID actor, String type, String message) {
        db.update(
                "insert into incident_events(id,organization_id,incident_id,actor_id,event_type,message) values (?,?,?,?,?,?)",
                UUID.randomUUID(),
                org,
                id,
                actor,
                type,
                message);
    }
}
