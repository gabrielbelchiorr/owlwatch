package dev.owlwatch.reporting.application;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Projeção pública. Expõe só nomes, estados, datas e os avisos escritos para o público: endereços,
 * causas, comentários, motivos de manutenção e responsáveis ficam de fora.
 */
@Service
public class PublicStatus {
    private static final int DAYS = 90;
    private static final int MAX_POSTS = 20;
    private final JdbcTemplate db;
    private final ServiceCatalog catalog;
    private final UptimeReports uptime;
    private final AuditService audit;
    private final String base;

    public PublicStatus(
            JdbcTemplate db,
            ServiceCatalog catalog,
            UptimeReports uptime,
            AuditService audit,
            @Value("${owlwatch.public-base-url}") String base) {
        this.db = db;
        this.catalog = catalog;
        this.uptime = uptime;
        this.audit = audit;
        this.base = base;
    }

    private Map<String, Object> page(String slug) {
        var pages =
                slug.matches("[a-z0-9][a-z0-9-]{2,59}")
                        ? db.queryForList(
                                "select organization_id,title from public_pages where slug=? and enabled",
                                slug)
                        : List.<Map<String, Object>>of();
        if (pages.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return pages.getFirst();
    }

    private List<Map<String, Object>> visible(UUID org) {
        return catalog.list(org, null, null).stream()
                .filter(s -> Boolean.TRUE.equals(s.get("publicVisible")))
                .toList();
    }

    public Map<String, Object> view(String slug) {
        var page = page(slug);
        UUID org = (UUID) page.get("organization_id");
        var history = uptime.daily(org, DAYS);
        var services =
                visible(org).stream()
                        .map(s -> {
                            var days = history.getOrDefault((UUID) s.get("id"), List.of());
                            var item = new LinkedHashMap<String, Object>();
                            item.put("name", s.get("name"));
                            item.put("status", s.get("status"));
                            item.put(
                                    "uptime",
                                    UptimeReports.uptime(
                                            sum(days, "total"), sum(days, "failures")));
                            item.put("daily", days);
                            return item;
                        })
                        .toList();
        var result = new LinkedHashMap<String, Object>();
        result.put("title", page.get("title"));
        result.put("updatedAt", Instant.now());
        result.put("days", DAYS);
        result.put("services", services);
        result.put("incidents", incidents(org));
        result.put(
                "maintenance",
                db.query(
                        "select s.name as service,w.starts_at,w.ends_at from service_windows w join monitored_services s on s.id=w.service_id where w.organization_id=? and s.public_visible and w.kind='MAINTENANCE' and w.cancelled_at is null and w.ends_at>now() order by w.starts_at limit 20",
                        Rows.MAP,
                        org));
        result.put("posts", posts(org));
        return result;
    }

    private static long sum(List<Map<String, Object>> days, String field) {
        return days.stream().mapToLong(d -> ((Number) d.get(field)).longValue()).sum();
    }

    private List<Map<String, Object>> incidents(UUID org) {
        return db.query(
                "select s.name as service,i.severity,i.opened_at,i.resolved_at from incidents i join monitored_services s on s.id=i.service_id where i.organization_id=? and s.public_visible and (i.status<>'RESOLVED' or i.opened_at>now()-interval '14 days') order by i.status='RESOLVED',i.opened_at desc limit 30",
                Rows.MAP,
                org);
    }

    public List<Map<String, Object>> posts(UUID org) {
        return db.query(
                "select id,title,message,created_at from status_posts where organization_id=? order by created_at desc limit "
                        + MAX_POSTS,
                Rows.MAP,
                org);
    }

    public Map<String, Object> publish(SessionUser user, String title, String message) {
        String heading = title == null ? "" : title.strip(),
                text = message == null ? "" : message.strip();
        if (heading.isEmpty() || heading.length() > 120 || text.isEmpty() || text.length() > 2000)
            throw new RuleViolation(
                    "Informe um título de até 120 caracteres e um texto de até 2.000.");
        UUID id = UUID.randomUUID();
        db.update(
                "insert into status_posts(id,organization_id,title,message,created_by) values (?,?,?,?,?)",
                id,
                user.organizationId(),
                heading,
                text,
                user.id());
        audit.record(user.organizationId(), user.id(), "STATUS_POST_PUBLISHED", id);
        return Map.of("id", id);
    }

    public void remove(SessionUser user, UUID id) {
        if (db.update(
                        "delete from status_posts where organization_id=? and id=?",
                        user.organizationId(),
                        id)
                == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.record(user.organizationId(), user.id(), "STATUS_POST_REMOVED", id);
    }

    public String feed(String slug) {
        var page = page(slug);
        UUID org = (UUID) page.get("organization_id");
        String link = base + "/status/" + slug;
        var xml =
                new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                        .append("<rss version=\"2.0\"><channel><title>")
                        .append(escape((String) page.get("title")))
                        .append("</title><link>")
                        .append(escape(link))
                        .append("</link><description>Avisos e incidentes</description>");
        for (var post : posts(org))
            item(
                    xml,
                    link,
                    "post-" + post.get("id"),
                    (String) post.get("title"),
                    (String) post.get("message"),
                    (Instant) post.get("createdAt"));
        for (var incident : incidents(org)) {
            Instant opened = (Instant) incident.get("openedAt"),
                    resolved = (Instant) incident.get("resolvedAt");
            String name = (String) incident.get("service");
            item(
                    xml,
                    link,
                    "incident-" + opened.toEpochMilli() + (resolved == null ? "" : "-resolved"),
                    (resolved == null ? "Instabilidade em " : "Resolvido: ") + name,
                    resolved == null
                            ? "Estamos com uma instabilidade em " + name + "."
                            : name + " voltou ao normal.",
                    resolved == null ? opened : resolved);
        }
        return xml.append("</channel></rss>").toString();
    }

    private static void item(
            StringBuilder xml, String link, String id, String title, String text, Instant at) {
        xml.append("<item><title>")
                .append(escape(title))
                .append("</title><link>")
                .append(escape(link))
                .append("</link><guid isPermaLink=\"false\">")
                .append(escape(id))
                .append("</guid><pubDate>")
                .append(DateTimeFormatter.RFC_1123_DATE_TIME.format(at.atOffset(ZoneOffset.UTC)))
                .append("</pubDate><description>")
                .append(escape(text))
                .append("</description></item>");
    }

    /** Selo para README ou rodapé. Só atributos SVG: a CSP da API não permite estilos. */
    public String badge(String slug) {
        var states =
                visible((UUID) page(slug).get("organization_id")).stream()
                        .map(s -> (String) s.get("status"))
                        .toList();
        String label, color;
        if (states.contains("DOWN")) {
            label = "fora do ar";
            color = "#c93a46";
        } else if (states.contains("DEGRADED") || states.contains("RECOVERING")) {
            label = "instável";
            color = "#9a6700";
        } else if (states.contains("UP")) {
            label = "no ar";
            color = "#1a7f4b";
        } else {
            label = "sem dados";
            color = "#5b6478";
        }
        int width = 58 + label.length() * 7 + 14;
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"20\" role=\"img\" aria-label=\"status: %s\"><rect width=\"%d\" height=\"20\" rx=\"4\" fill=\"%s\"/><path d=\"M4 0h50v20H4a4 4 0 0 1-4-4V4a4 4 0 0 1 4-4z\" fill=\"#252a3a\"/><g fill=\"#fff\" font-family=\"Verdana,DejaVu Sans,sans-serif\" font-size=\"11\"><text x=\"8\" y=\"14\">status</text><text x=\"61\" y=\"14\">%s</text></g></svg>"
                .formatted(width, label, width, color, label);
    }

    private static String escape(String text) {
        return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
