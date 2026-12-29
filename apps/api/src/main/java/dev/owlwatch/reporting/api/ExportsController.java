package dev.owlwatch.reporting.api;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import dev.owlwatch.reporting.application.CsvDocument;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Clock;
import java.sql.Timestamp;
import java.util.*;

@RestController
@RequestMapping("/api/v1/exports")
public class ExportsController {
    private static final int LIMIT = 10000;
    private final JdbcTemplate db;
    private final ServiceCatalog services;
    private final Clock clock;

    public ExportsController(JdbcTemplate db, ServiceCatalog services, Clock clock) {
        this.db = db;
        this.services = services;
        this.clock = clock;
    }

    @GetMapping("/services/{id}/checks.csv")
    public ResponseEntity<byte[]> checks(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "24") int hours) {
        validateHours(hours);
        services.get(user.organizationId(), id);
        var end = clock.instant();
        var rows =
                db.queryForList(
                        "select checked_at,http_status,latency_ms,outcome,error_code,slo_eligible from check_results where organization_id=? and service_id=? and checked_at>=? and checked_at<=? order by checked_at desc,id desc limit ?",
                        user.organizationId(),
                        id,
                        Timestamp.from(end.minusSeconds(hours * 3600L)),
                        Timestamp.from(end),
                        LIMIT + 1);
        return document(
                "checks-" + id + ".csv",
                end.toString(),
                List.of(
                        "checked_at",
                        "http_status",
                        "latency_ms",
                        "outcome",
                        "error_code",
                        "slo_eligible"),
                rows);
    }

    @GetMapping("/incidents.csv")
    public ResponseEntity<byte[]> incidents(
            @AuthenticationPrincipal SessionUser user,
            @RequestParam(defaultValue = "168") int hours,
            @RequestParam(defaultValue = "") String status) {
        validateHours(hours);
        if (!Set.of("", "OPEN", "ACKNOWLEDGED", "RESOLVED").contains(status))
            throw new RuleViolation("Estado inválido.");
        var end = clock.instant();
        var rows =
                db.queryForList(
                        "select i.id,s.name as service_name,i.title,i.severity,i.status,i.opened_at,i.acknowledged_at,i.resolved_at from incidents i join monitored_services s on s.id=i.service_id and s.organization_id=i.organization_id where i.organization_id=? and i.opened_at>=? and i.opened_at<=? and (?='' or i.status=?) order by i.opened_at desc,i.id desc limit ?",
                        user.organizationId(),
                        Timestamp.from(end.minusSeconds(hours * 3600L)),
                        Timestamp.from(end),
                        status,
                        status,
                        LIMIT + 1);
        return document(
                "incidents.csv",
                end.toString(),
                List.of(
                        "id",
                        "service_name",
                        "title",
                        "severity",
                        "status",
                        "opened_at",
                        "acknowledged_at",
                        "resolved_at"),
                rows);
    }

    private ResponseEntity<byte[]> document(
            String filename,
            String generatedAt,
            List<String> headers,
            List<Map<String, Object>> rows) {
        var selected =
                rows.stream()
                        .limit(LIMIT)
                        .map(row -> headers.stream().map(row::get).toList())
                        .toList();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + filename + "\"")
                .header("X-Export-Truncated", Boolean.toString(rows.size() > LIMIT))
                .header("X-Export-Limit", Integer.toString(LIMIT))
                .header("X-Export-Generated-At", generatedAt)
                .body(CsvDocument.encode(headers, selected));
    }

    private static void validateHours(int hours) {
        if (hours < 1 || hours > 168) throw new RuleViolation("Período entre 1 e 168 horas.");
    }
}
