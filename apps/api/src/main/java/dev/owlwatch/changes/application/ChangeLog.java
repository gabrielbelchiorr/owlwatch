package dev.owlwatch.changes.application;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.application.MfaService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.shared.OperationsChanged;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.persistence.Rows;
import dev.owlwatch.shared.security.FixedWindowLimiter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

/**
 * Deploys informados pelo CI e a relação deles com incidentes.
 *
 * <p>A relação é temporal (mudança até {@value #WINDOW_MINUTES} minutos antes da abertura). É uma
 * pista para a investigação, não uma causa comprovada, e a interface diz isso.
 */
@Service
public class ChangeLog {
    public static final int WINDOW_MINUTES = 60;
    static final String TOKEN_PREFIX = "owl_";
    private static final int MAX_TOKENS = 10;
    private final JdbcTemplate db;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final FixedWindowLimiter limiter;

    public ChangeLog(
            JdbcTemplate db, AuditService audit, ApplicationEventPublisher events, Clock clock) {
        this.db = db;
        this.audit = audit;
        this.events = events;
        this.limiter = new FixedWindowLimiter(clock, 10_000);
    }

    public List<Map<String, Object>> tokens(UUID org) {
        return db.query(
                "select id,name,created_at,last_used_at from integration_tokens where organization_id=? and revoked_at is null order by created_at",
                Rows.MAP,
                org);
    }

    /** O valor do token só existe nesta resposta; o banco guarda apenas o hash. */
    @Transactional
    public Map<String, Object> createToken(SessionUser user, String name) {
        String clean = name == null ? "" : name.strip();
        if (clean.length() < 2 || clean.length() > 60)
            throw new RuleViolation("Informe um nome de 2 a 60 caracteres para o token.");
        db.queryForObject(
                "select id from organizations where id=? for update",
                UUID.class,
                user.organizationId());
        if (db.queryForObject(
                        "select count(*) from integration_tokens where organization_id=? and revoked_at is null",
                        Integer.class,
                        user.organizationId())
                >= MAX_TOKENS)
            throw new RuleViolation("Limite de 10 tokens ativos. Revogue um que não usa mais.");
        String token = TOKEN_PREFIX + MfaService.randomToken();
        UUID id = UUID.randomUUID();
        db.update(
                "insert into integration_tokens(id,organization_id,name,token_hash,created_by) values (?,?,?,?,?)",
                id,
                user.organizationId(),
                clean,
                MfaService.hash(token),
                user.id());
        audit.record(user.organizationId(), user.id(), "INTEGRATION_TOKEN_CREATED", id);
        return Map.of("id", id, "name", clean, "token", token);
    }

    @Transactional
    public void revokeToken(SessionUser user, UUID id) {
        int revoked =
                db.update(
                        "update integration_tokens set revoked_at=now() where organization_id=? and id=? and revoked_at is null",
                        user.organizationId(),
                        id);
        if (revoked == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.record(user.organizationId(), user.id(), "INTEGRATION_TOKEN_REVOKED", id);
    }

    /**
     * Registra um deploy enviado pelo CI. Repetir a mesma versão em até 10 minutos (nova tentativa
     * do pipeline) devolve o registro existente.
     */
    @Transactional
    public Map<String, Object> register(
            String token, UUID service, String version, String description) {
        UUID org = authenticate(token);
        if (service == null
                || version == null
                || !version.matches("[A-Za-z0-9][A-Za-z0-9._/+-]{0,99}"))
            throw new RuleViolation(
                    "Informe serviceId e uma versão de até 100 caracteres (letras, números e . _ / + -).");
        String text = description == null ? "" : description.strip();
        if (text.length() > 500) throw new RuleViolation("A descrição aceita até 500 caracteres.");
        // O lock serializa tentativas simultâneas do pipeline e confirma que o serviço é da equipe.
        if (db.queryForList(
                        "select id from monitored_services where organization_id=? and id=? for update",
                        org,
                        service)
                .isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var existing =
                db.queryForList(
                        "select id from service_annotations where organization_id=? and service_id=? and kind='DEPLOY' and version=? and occurred_at>now()-interval '10 minutes' limit 1",
                        UUID.class,
                        org,
                        service,
                        version);
        if (!existing.isEmpty()) return Map.of("id", existing.getFirst(), "duplicate", true);
        UUID id = UUID.randomUUID();
        db.update(
                "insert into service_annotations(id,organization_id,service_id,kind,message,version) values (?,?,?,'DEPLOY',?,?)",
                id,
                org,
                service,
                text.isEmpty() ? "Deploy " + version : text,
                version);
        audit.record(org, null, "DEPLOY_REGISTERED", service);
        events.publishEvent(new OperationsChanged(org));
        return Map.of("id", id, "duplicate", false);
    }

    private UUID authenticate(String token) {
        if (token == null || !token.matches(TOKEN_PREFIX + "[A-Za-z0-9_-]{43}"))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var rows =
                db.queryForList(
                        "update integration_tokens set last_used_at=now() where token_hash=? and revoked_at is null returning id,organization_id",
                        MfaService.hash(token));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var row = rows.getFirst();
        if (!limiter.acquire(row.get("id").toString(), 60, Duration.ofMinutes(1)).allowed())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        return (UUID) row.get("organization_id");
    }

    /**
     * Deploys e alterações registrados pouco antes de um instante, do mais próximo ao mais antigo.
     */
    public List<Map<String, Object>> before(UUID org, UUID service, Instant moment) {
        return db.query(
                "select id,kind,version,message,occurred_at from service_annotations where organization_id=? and service_id=? and kind in ('DEPLOY','CHANGE') and occurred_at<=? and occurred_at>?::timestamptz-make_interval(mins=>?) order by occurred_at desc limit 5",
                Rows.MAP,
                org,
                service,
                Rows.time(moment),
                Rows.time(moment),
                WINDOW_MINUTES);
    }

    /** Frase para o alerta de abertura; vazia se não houve deploy recente. */
    public String recentDeployHint(UUID org, UUID service) {
        var rows =
                db.queryForList(
                        "select coalesce(version,left(message,80)) as label,floor(extract(epoch from now()-occurred_at)/60)::int as minutes from service_annotations where organization_id=? and service_id=? and kind='DEPLOY' and occurred_at>now()-make_interval(mins=>?) order by occurred_at desc limit 1",
                        org,
                        service,
                        WINDOW_MINUTES);
        if (rows.isEmpty()) return "";
        int minutes = ((Number) rows.getFirst().get("minutes")).intValue();
        return " Último deploy: "
                + rows.getFirst().get("label")
                + (minutes < 1 ? ", há menos de 1 min." : ", há " + minutes + " min.");
    }

    /** Deploys dos últimos 30 dias e quantos foram seguidos de um incidente automático. */
    public Map<String, Object> deploymentHealth(UUID org, UUID service) {
        var row =
                db.queryForMap(
                        "select count(*) as total,count(*) filter(where exists(select 1 from incidents i where i.organization_id=a.organization_id and i.service_id=a.service_id and i.source='AUTOMATIC' and i.opened_at>=a.occurred_at and i.opened_at<a.occurred_at+make_interval(mins=>?))) as followed from service_annotations a where a.organization_id=? and a.service_id=? and a.kind='DEPLOY' and a.occurred_at>now()-interval '30 days'",
                        WINDOW_MINUTES,
                        org,
                        service);
        long total = ((Number) row.get("total")).longValue();
        long followed = ((Number) row.get("followed")).longValue();
        var result = new LinkedHashMap<String, Object>();
        result.put("days", 30);
        result.put("total", total);
        result.put("followedByIncident", followed);
        result.put("rate", total == 0 ? null : 100.0 * followed / total);
        return result;
    }
}
