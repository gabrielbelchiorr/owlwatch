package dev.owlwatch.reporting.application;

import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.*;
import java.time.temporal.*;
import java.util.*;

/**
 * Disponibilidade por período. "No ar" conta respostas válidas, mesmo lentas; a lentidão tem a
 * própria meta (SLO). Horas já consolidadas vêm dos agregados; as mais recentes, das checagens.
 */
@Service
public class UptimeReports {
    private static final String HOURS =
            "with hours as (select service_id,hour,total,failures,latency_total,latency_count from hourly_metrics where organization_id=? and hour>=? union all select c.service_id,date_trunc('hour',c.checked_at),count(*),count(*) filter(where c.outcome='FAILED'),coalesce(sum(c.latency_ms),0),count(c.latency_ms) from check_results c where c.organization_id=? and c.checked_at>=? and not exists(select 1 from hourly_metrics h where h.service_id=c.service_id and h.hour=date_trunc('hour',c.checked_at)) group by 1,2) ";
    private final JdbcTemplate db;
    private final NotificationService notifications;
    private final Clock clock;
    private final boolean enabled;

    public UptimeReports(
            JdbcTemplate db,
            NotificationService notifications,
            Clock clock,
            @Value("${owlwatch.engine-enabled:true}") boolean enabled) {
        this.db = db;
        this.notifications = notifications;
        this.clock = clock;
        this.enabled = enabled;
    }

    private Object[] hours(UUID org, Instant from) {
        Instant recent = clock.instant().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(3));
        return new Object[] {
            org, Rows.time(from), org, Rows.time(from.isAfter(recent) ? from : recent)
        };
    }

    /** Total e falhas por serviço e dia (UTC). */
    public Map<UUID, List<Map<String, Object>>> daily(UUID org, int days) {
        Instant from =
                clock.instant().truncatedTo(ChronoUnit.DAYS).minus(Duration.ofDays(days - 1L));
        var result = new HashMap<UUID, List<Map<String, Object>>>();
        for (var row :
                db.query(
                        HOURS
                                + "select service_id,to_char(hour at time zone 'UTC','YYYY-MM-DD') as day,sum(total)::bigint as total,sum(failures)::bigint as failures from hours group by 1,2 order by 1,2",
                        Rows.MAP,
                        hours(org, from)))
            result.computeIfAbsent((UUID) row.remove("serviceId"), id -> new ArrayList<>())
                    .add(row);
        return result;
    }

    public Map<String, Object> summary(UUID org, int days) {
        if (!Set.of(7, 30, 90).contains(days))
            throw new RuleViolation("Período de 7, 30 ou 90 dias.");
        Instant now = clock.instant(), from = now.minus(Duration.ofDays(days));
        // Os agregados duram 90 dias: não há período anterior para comparar com 90.
        Instant before = days == 90 ? from : from.minus(Duration.ofDays(days));
        var args = new ArrayList<>(List.of(hours(org, before)));
        Object start = Rows.time(from);
        args.addAll(List.of(start, start, start, start, start, start));
        args.addAll(List.of(start, start, org, org));
        var services =
                db.query(
                        HOURS
                                + ",uptime as (select service_id,(sum(total) filter(where hour>=?))::bigint as total,(sum(failures) filter(where hour>=?))::bigint as failures,(sum(latency_total) filter(where hour>=?))::float8/nullif(sum(latency_count) filter(where hour>=?),0)::float8 as latency,(sum(total) filter(where hour<?))::bigint as previous_total,(sum(failures) filter(where hour<?))::bigint as previous_failures from hours group by 1),"
                                + "outages as (select service_id,count(*) as incidents,coalesce(sum(seconds) filter(where severity='CRITICAL'),0)::bigint as downtime,coalesce(max(seconds) filter(where severity='CRITICAL'),0)::bigint as longest from (select service_id,severity,extract(epoch from coalesce(resolved_at,now())-greatest(opened_at,?)) as seconds from incidents where (resolved_at is null or resolved_at>?) and organization_id=?) i group by 1) "
                                + "select s.id,s.name,s.endpoint,s.enabled,s.slo_target,coalesce(u.total,0) as total,coalesce(u.failures,0) as failures,u.latency as mean_latency_ms,u.previous_total,u.previous_failures,coalesce(o.incidents,0) as incidents,coalesce(o.downtime,0) as downtime_seconds,coalesce(o.longest,0) as longest_seconds from monitored_services s left join uptime u on u.service_id=s.id left join outages o on o.service_id=s.id where s.organization_id=? order by s.name",
                        Rows.MAP,
                        args.toArray());
        long total = 0, failures = 0, incidents = 0, downtime = 0;
        for (var s : services) {
            s.put("uptime", uptime(s.get("total"), s.get("failures")));
            s.put(
                    "previousUptime",
                    uptime(s.remove("previousTotal"), s.remove("previousFailures")));
            total += number(s.get("total"));
            failures += number(s.get("failures"));
            incidents += number(s.get("incidents"));
            downtime += number(s.get("downtimeSeconds"));
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("days", days);
        result.put("from", from);
        result.put("to", now);
        result.put("uptime", uptime(total, failures));
        result.put("checks", total);
        result.put("incidents", incidents);
        result.put("downtimeSeconds", downtime);
        result.put("services", services);
        return result;
    }

    public static Double uptime(Object total, Object failures) {
        long n = number(total);
        return n == 0 ? null : 100.0 * (n - number(failures)) / n;
    }

    private static long number(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    @Scheduled(fixedDelay = 1_800_000, initialDelay = 60_000)
    void tick() {
        if (enabled) weekly();
    }

    /**
     * Resumo de segunda-feira às 11h UTC (8h em Brasília). Se o servidor estava desligado, sai
     * assim que ele voltar; a chave da semana impede um segundo envio.
     */
    public void weekly() {
        var now = clock.instant().atOffset(ZoneOffset.UTC);
        var due =
                now.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .truncatedTo(ChronoUnit.DAYS)
                        .plusHours(11);
        if (now.isBefore(due)) return;
        for (UUID org :
                db.queryForList(
                        "select distinct organization_id from hourly_metrics m where hour<? and hour>=? and not exists(select 1 from notifications n where n.organization_id=m.organization_id and n.event_key='weekly:'||?)",
                        UUID.class,
                        Rows.time(due.toInstant()),
                        Rows.time(due.toInstant().minus(Duration.ofDays(7))),
                        due.toLocalDate().toString())) {
            var report = summary(org, 7);
            if (report.get("uptime") == null) continue;
            notifications.announce(
                    org,
                    "weekly:" + due.toLocalDate(),
                    "INFO",
                    "Resumo da semana",
                    describe(report),
                    "/reports");
        }
    }

    static String describe(Map<String, Object> report) {
        long incidents = number(report.get("incidents")),
                minutes = Math.ceilDiv(number(report.get("downtimeSeconds")), 60);
        var text = new StringBuilder("No ar em ").append(percent(report.get("uptime")));
        text.append(" das checagens. ")
                .append(
                        incidents == 0
                                ? "Nenhum incidente."
                                : incidents
                                        + (incidents == 1 ? " incidente" : " incidentes")
                                        + (minutes == 0
                                                ? "."
                                                : ", " + minutes + " min fora do ar no total."));
        ((List<?>) report.get("services"))
                .stream()
                        .map(s -> (Map<?, ?>) s)
                        .filter(s -> number(s.get("failures")) > 0)
                        .min(Comparator.comparingDouble(s -> (Double) s.get("uptime")))
                        .ifPresent(s ->
                                text.append(" Pior resultado: ")
                                        .append(s.get("name"))
                                        .append(", com ")
                                        .append(percent(s.get("uptime")))
                                        .append('.'));
        return text.toString();
    }

    /** Arredonda para baixo: 99,996% não pode aparecer como 100%. */
    private static String percent(Object value) {
        return new java.math.BigDecimal((Double) value)
                        .setScale(2, java.math.RoundingMode.DOWN)
                        .stripTrailingZeros()
                        .toPlainString()
                        .replace('.', ',')
                + "%";
    }
}
