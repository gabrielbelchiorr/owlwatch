package dev.owlwatch.reporting.application;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.changes.application.ChangeLog;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import dev.owlwatch.monitoring.infrastructure.Connectivity;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.*;
import java.util.*;

@Service
public class ReportingService {
    private static final Logger log = LoggerFactory.getLogger(ReportingService.class);
    private final JdbcTemplate db;
    private final ServiceCatalog catalog;
    private final Clock clock;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final ChangeLog changes;
    private final Connectivity connectivity;

    public ReportingService(
            JdbcTemplate db,
            ServiceCatalog catalog,
            Clock clock,
            NotificationService notifications,
            TransactionTemplate tx,
            ChangeLog changes,
            Connectivity connectivity) {
        this.db = db;
        this.catalog = catalog;
        this.clock = clock;
        this.notifications = notifications;
        this.tx = tx;
        this.changes = changes;
        this.connectivity = connectivity;
    }

    public Object dashboard(UUID org, int hours, String environment, String status) {
        validateHours(hours);
        var services = catalog.list(org, environment, status);
        String subset =
                "{"
                        + services.stream()
                                .map(v -> v.get("id").toString())
                                .collect(java.util.stream.Collectors.joining(","))
                        + "}";
        var counts = new LinkedHashMap<String, Long>();
        for (String s : List.of("UP", "RECOVERING", "DEGRADED", "DOWN", "UNKNOWN", "PAUSED"))
            counts.put(s, services.stream().filter(v -> s.equals(v.get("status"))).count());
        var result = new LinkedHashMap<String, Object>();
        result.put("services", services);
        result.put("counts", counts);
        result.put("generatedAt", clock.instant());
        result.put(
                "activeIncidents",
                db.queryForObject(
                        "select count(*) from incidents where organization_id=? and service_id=any(?::uuid[]) and status<>'RESOLVED'",
                        Long.class,
                        org,
                        subset));
        result.put("metrics", aggregate(org, null, hours, subset));
        result.put("series", series(org, null, hours, subset));
        result.put(
                "incidentMetrics",
                db.query(
                                "select avg(extract(epoch from acknowledged_at-opened_at)) as mtta_seconds,avg(extract(epoch from resolved_at-opened_at)) as mttr_seconds,count(*) as incident_count from incidents where organization_id=? and opened_at>=? and service_id=any(?::uuid[])",
                                Rows.MAP,
                                org,
                                since(hours),
                                subset)
                        .getFirst());
        var engine =
                db.query(
                                "select count(*) filter(where enabled and next_check_at<now()-interval '30 seconds' and not (endpoint='heartbeat' and last_check_at is null)) as overdue,count(*) filter(where enabled and (last_check_at is null or last_check_at<now()-make_interval(secs=>interval_seconds*3)) and not (endpoint='heartbeat' and last_check_at is null)) as stale from monitored_services where organization_id=?",
                                Rows.MAP,
                                org)
                        .getFirst();
        engine.put("offline", connectivity.offline());
        result.put("engine", engine);
        result.put(
                "timeline",
                db.query(
                        "select e.id,e.event_type,e.message,e.occurred_at,i.service_id,s.name as service_name from incident_events e join incidents i on i.id=e.incident_id join monitored_services s on s.id=i.service_id where e.organization_id=? and i.service_id=any(?::uuid[]) order by e.occurred_at desc limit 20",
                        Rows.MAP,
                        org,
                        subset));
        return result;
    }

    private java.sql.Timestamp since(int hours) {
        return Rows.time(clock.instant().minusSeconds(hours * 3600L));
    }

    public Map<String, Object> aggregate(UUID org, UUID service, int hours) {
        return aggregate(org, service, hours, null);
    }

    private Map<String, Object> aggregate(UUID org, UUID service, int hours, String subset) {
        validateHours(hours);
        var row =
                db.query(
                                "select count(*) as total,count(*) filter(where slo_eligible) as eligible,count(*) filter(where outcome='HEALTHY' and slo_eligible) as healthy,count(*) filter(where outcome='FAILED') as failures,count(*) filter(where error_code='TIMEOUT') as timeouts,avg(latency_ms) as mean_latency_ms,percentile_cont(0.5) within group(order by latency_ms) as p50,percentile_cont(0.95) within group(order by latency_ms) as p95 from check_results where organization_id=? and (?::uuid is null or service_id=?::uuid) and checked_at>=? and (?::uuid[] is null or service_id=any(?::uuid[]))",
                                Rows.MAP,
                                org,
                                service,
                                service,
                                since(hours),
                                subset,
                                subset)
                        .getFirst();
        long total = ((Number) row.get("total")).longValue(),
                eligible = ((Number) row.get("eligible")).longValue(),
                healthy = ((Number) row.get("healthy")).longValue();
        row.put("successRate", eligible == 0 ? null : 100.0 * healthy / eligible);
        double expected =
                Optional.ofNullable(
                                db.queryForObject(
                                        "select sum(extract(epoch from now()-greatest(created_at,?))/interval_seconds) from monitored_services where organization_id=? and (?::uuid is null or id=?::uuid) and (?::uuid[] is null or id=any(?::uuid[]))",
                                        Double.class,
                                        since(hours),
                                        org,
                                        service,
                                        service,
                                        subset,
                                        subset))
                        .orElse(0.0);
        row.put(
                "estimatedCoverage",
                expected <= 0 ? null : Math.min(100.0, 100.0 * total / Math.max(1, expected)));
        row.put(
                "coverageNote",
                "Estimativa por intervalo cadastrado; pausas e alterações de intervalo podem reduzir sua precisão.");
        return row;
    }

    public Object service(UUID org, UUID id, int hours) {
        var result = new LinkedHashMap<String, Object>();
        var service = catalog.get(org, id);
        result.put("service", service);
        result.put("metrics", aggregate(org, id, hours));
        result.put("series", series(org, id, hours));
        result.put("slo", slo(org, id, ((Number) service.get("sloTarget")).doubleValue()));
        result.put("annotations", catalog.annotations(org, id));
        result.put("deployments", changes.deploymentHealth(org, id));
        result.put("windows", catalog.windows(org, id));
        result.put(
                "certificateExpiresAt",
                db.query(
                        "select certificate_expires_at from check_results where organization_id=? and service_id=? and certificate_expires_at is not null order by checked_at desc limit 1",
                        Rows.MAP,
                        org,
                        id));
        return result;
    }

    public Object series(UUID org, UUID service, int hours) {
        return series(org, service, hours, null);
    }

    private Object series(UUID org, UUID service, int hours, String subset) {
        validateHours(hours);
        return db.query(
                "select date_trunc('minute',checked_at) as bucket,count(*) as total,count(*) filter(where outcome='HEALTHY') as healthy,count(*) filter(where outcome='FAILED') as failures,avg(latency_ms) as mean_latency_ms,percentile_cont(0.95) within group(order by latency_ms) as p95 from check_results where organization_id=? and (?::uuid is null or service_id=?::uuid) and checked_at>=? and (?::uuid[] is null or service_id=any(?::uuid[])) group by 1 order by 1 limit 10080",
                Rows.MAP,
                org,
                service,
                service,
                since(hours),
                subset,
                subset);
    }

    public Map<String, Object> slo(UUID org, UUID id, double target) {
        var metrics = aggregate(org, id, 168);
        long n = ((Number) metrics.get("eligible")).longValue();
        var out = new LinkedHashMap<String, Object>();
        out.put("target", target);
        out.put("windowDays", 7);
        out.put("samples", n);
        double rate =
                metrics.get("successRate") == null
                        ? 0
                        : ((Number) metrics.get("successRate")).doubleValue();
        out.put("successRate", n == 0 ? null : rate);
        out.put(
                "budgetRemainingPercent",
                n == 0 ? null : Math.max(0, Math.min(100, 100 * (rate - target) / (100 - target))));
        out.put("burn1h", burn(org, id, target, 60));
        out.put("burn5m", burn(org, id, target, 5));
        out.put("burn6h", burn(org, id, target, 360));
        out.put("burn30m", burn(org, id, target, 30));
        out.put(
                "sufficientData",
                n >= 30
                        && metrics.get("estimatedCoverage") instanceof Number coverage
                        && coverage.doubleValue() >= 70);
        return out;
    }

    private Double burn(UUID org, UUID id, double target, int minutes) {
        var row =
                db.queryForMap(
                        "select count(*) as n,count(*) filter(where outcome<>'HEALTHY') as bad from check_results where organization_id=? and service_id=? and slo_eligible and checked_at>=?",
                        org,
                        id,
                        Rows.time(clock.instant().minusSeconds(minutes * 60L)));
        long n = ((Number) row.get("n")).longValue();
        return n < 5 ? null : (((Number) row.get("bad")).doubleValue() / n) / (1 - target / 100);
    }

    @Scheduled(fixedDelay = 60000)
    public void sloAlerts() {
        // Triagem em uma consulta sobre os últimos 30 minutos. Antes, cada minuto recalculava o SLO
        // de
        // sete dias (com percentis) de todos os serviços, inclusive os saudáveis.
        Instant now = clock.instant();
        for (var row :
                db.queryForList(
                        "select s.id,s.organization_id,s.name,s.slo_target from monitored_services s cross join lateral (select count(*) filter(where checked_at>=?) as n5,count(*) filter(where checked_at>=? and outcome<>'HEALTHY') as b5,count(*) filter(where checked_at>=?) as n30,count(*) filter(where checked_at>=? and outcome<>'HEALTHY') as b30 from check_results c where c.organization_id=s.organization_id and c.service_id=s.id and c.slo_eligible and c.checked_at>=?) w where s.enabled and ((w.n5>=5 and w.b5>14.4*(1-s.slo_target/100)*w.n5) or (w.n30>=5 and w.b30>6*(1-s.slo_target/100)*w.n30))",
                        minutesBefore(now, 5),
                        minutesBefore(now, 5),
                        minutesBefore(now, 30),
                        minutesBefore(now, 30),
                        minutesBefore(now, 30))) {
            UUID org = (UUID) row.get("organization_id"), id = (UUID) row.get("id");
            var result = slo(org, id, ((Number) row.get("slo_target")).doubleValue());
            if (Boolean.TRUE.equals(result.get("sufficientData"))
                    && (over(result, "burn1h", 14.4) && over(result, "burn5m", 14.4)
                            || over(result, "burn6h", 6) && over(result, "burn30m", 6)))
                notifications.publish(
                        org,
                        id,
                        id
                                + ":slo:"
                                + clock.instant()
                                        .atOffset(ZoneOffset.UTC)
                                        .toString()
                                        .substring(0, 13),
                        "WARNING",
                        "Consumo elevado do orçamento: " + row.get("name"),
                        "SLO de checagens em risco. Revise falhas, cobertura e latência.");
        }
    }

    private static java.sql.Timestamp minutesBefore(Instant now, int minutes) {
        return Rows.time(now.minusSeconds(minutes * 60L));
    }

    private boolean over(Map<String, Object> map, String field, double threshold) {
        return map.get(field) instanceof Number n && n.doubleValue() > threshold;
    }

    private static final String CONSOLIDATE =
            "insert into hourly_metrics(organization_id,service_id,hour,total,healthy,failures,latency_total,latency_count,latency_buckets) select organization_id,service_id,date_trunc('hour',checked_at),count(*),count(*) filter(where outcome='HEALTHY'),count(*) filter(where outcome='FAILED'),coalesce(sum(latency_ms),0),count(latency_ms),jsonb_build_array(count(*) filter(where latency_ms<=100),count(*) filter(where latency_ms>100 and latency_ms<=500),count(*) filter(where latency_ms>500 and latency_ms<=1000),count(*) filter(where latency_ms>1000 and latency_ms<=5000),count(*) filter(where latency_ms>5000)) from check_results where checked_at>=? and checked_at<? group by 1,2,3 on conflict(service_id,hour) do update set total=excluded.total,healthy=excluded.healthy,failures=excluded.failures,latency_total=excluded.latency_total,latency_count=excluded.latency_count,latency_buckets=excluded.latency_buckets where excluded.total>=hourly_metrics.total";

    public static final int RETENTION_BATCH = 5000;
    static final int RETENTION_MAX_BATCHES = 400;

    /**
     * Retenção horária. Antes, um único DELETE de 5 mil linhas por hora não acompanhava 100
     * serviços a cada 30 s (cerca de 12 mil checagens por hora) e a tabela crescia sem limite.
     *
     * <p>1) Consolida as últimas 26 horas completas (dados recentes) e todo o backlog anterior ao
     * corte de 7 dias, que é exatamente o que será removido. Histogramas fixos preservam a
     * distribuição; um lote parcialmente removido nunca reduz um agregado (guarda {@code >=}). 2)
     * Remove em lotes curtos, cada um em sua própria transação, para não segurar locks nem gerar
     * uma transação gigante. 3) Limpa tabelas auxiliares.
     */
    @Scheduled(cron = "0 15 * * * *", zone = "UTC")
    public void retention() {
        Instant hour = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        Instant cutoff = hour.minus(Duration.ofDays(7));
        tx.executeWithoutResult(status -> {
            db.update(CONSOLIDATE, Rows.time(hour.minus(Duration.ofHours(26))), Rows.time(hour));
            db.update(CONSOLIDATE, Rows.time(cutoff.minus(Duration.ofDays(83))), Rows.time(cutoff));
        });
        int batches = 0, deleted;
        do {
            deleted =
                    db.update(
                            "delete from check_results where id in (select id from check_results where checked_at<? order by checked_at limit ?)",
                            Rows.time(cutoff),
                            RETENTION_BATCH);
            batches++;
        } while (deleted == RETENTION_BATCH && batches < RETENTION_MAX_BATCHES);
        if (deleted == RETENTION_BATCH) log.warn("retention_backlog_remaining batches={}", batches);
        db.update("delete from hourly_metrics where hour<now()-interval '90 days'");
        db.update("delete from channel_outbox where created_at<now()-interval '7 days'");
        db.update("delete from mail_outbox where created_at<now()-interval '7 days'");
        db.update("delete from identity_tokens where expires_at<now()-interval '1 day'");
        db.update("delete from notifications where created_at<now()-interval '90 days'");
    }

    /**
     * Disponibilidade diária (UTC) de 30 ou 90 dias a partir dos agregados horários, que sobrevivem
     * à retenção de 7 dias dos dados brutos. Conta checagens saudáveis, inclusive em manutenção;
     * não é o SLO (que exclui amostras de manutenção) e a hora corrente entra só após a
     * consolidação.
     */
    public Map<String, Object> availability(UUID org, UUID id, int days) {
        if (days != 30 && days != 90) throw new RuleViolation("Período de 30 ou 90 dias.");
        catalog.get(org, id);
        Instant from =
                clock.instant()
                        .truncatedTo(java.time.temporal.ChronoUnit.DAYS)
                        .minus(Duration.ofDays(days - 1L));
        var daily =
                db.query(
                        "select to_char(hour at time zone 'UTC','YYYY-MM-DD') as day,sum(total) as total,sum(healthy) as healthy,sum(failures) as failures from hourly_metrics where organization_id=? and service_id=? and hour>=? group by 1 order by 1",
                        Rows.MAP,
                        org,
                        id,
                        Rows.time(from));
        long total = daily.stream().mapToLong(d -> ((Number) d.get("total")).longValue()).sum();
        long healthy = daily.stream().mapToLong(d -> ((Number) d.get("healthy")).longValue()).sum();
        var result = new LinkedHashMap<String, Object>();
        result.put("days", days);
        result.put("from", from);
        result.put("total", total);
        result.put("healthy", healthy);
        result.put("successRate", total == 0 ? null : 100.0 * healthy / total);
        result.put("daily", daily);
        return result;
    }

    public Object hourly(UUID org, UUID id) {
        catalog.get(org, id);
        return db.query(
                "select hour,total,healthy,failures,latency_total,latency_count,latency_buckets::text as latency_buckets from hourly_metrics where organization_id=? and service_id=? order by hour desc limit 2160",
                Rows.MAP,
                org,
                id);
    }

    private void validateHours(int hours) {
        if (hours < 1 || hours > 168) throw new RuleViolation("Período entre 1 e 168 horas.");
    }
}
