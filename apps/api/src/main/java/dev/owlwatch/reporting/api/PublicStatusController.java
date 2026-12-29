package dev.owlwatch.reporting.api;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;

@RestController
public class PublicStatusController {
    private final JdbcTemplate db;
    private final ServiceCatalog catalog;
    private final AuditService audit;

    public PublicStatusController(JdbcTemplate db, ServiceCatalog catalog, AuditService audit) {
        this.db = db;
        this.catalog = catalog;
        this.audit = audit;
    }

    @GetMapping("/api/v1/status-page")
    @PreAuthorize("hasRole('ADMIN')")
    public Object config(@AuthenticationPrincipal SessionUser u) {
        var rows =
                db.queryForList(
                        "select slug,title,enabled from public_pages where organization_id=?",
                        u.organizationId());
        return rows.isEmpty() ? Map.of("slug", "", "title", "", "enabled", false) : rows.getFirst();
    }

    @PutMapping("/api/v1/status-page")
    @PreAuthorize("hasRole('ADMIN')")
    public void config(@AuthenticationPrincipal SessionUser u, @RequestBody Page input) {
        if (input.slug() == null
                || !input.slug().matches("[a-z0-9][a-z0-9-]{2,59}")
                || input.title() == null
                || input.title().isBlank()
                || input.title().length() > 100)
            throw new RuleViolation(
                    "Use um identificador de 3 a 60 letras minúsculas, números ou hífens e um título de até 100 caracteres.");
        db.update(
                "insert into public_pages(organization_id,slug,title,enabled) values (?,?,?,?) on conflict(organization_id) do update set slug=excluded.slug,title=excluded.title,enabled=excluded.enabled",
                u.organizationId(),
                input.slug(),
                input.title(),
                input.enabled());
        audit.record(u.organizationId(), u.id(), "STATUS_PAGE_UPDATED", u.organizationId());
    }

    @GetMapping("/api/v1/public/status/{slug}")
    public Object status(@PathVariable String slug) {
        if (!slug.matches("[a-z0-9][a-z0-9-]{2,59}"))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var pages =
                db.queryForList(
                        "select organization_id,title from public_pages where slug=? and enabled",
                        slug);
        if (pages.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var page = pages.getFirst();
        UUID org = (UUID) page.get("organization_id");
        var services =
                catalog.list(org, null, null).stream()
                        .filter(s -> Boolean.TRUE.equals(s.get("publicVisible")))
                        .map(s -> Map.of("name", s.get("name"), "status", s.get("status")))
                        .toList();
        // Sem endpoints, IDs internos, e-mails, comentários, responsáveis ou runbooks.
        return Map.of(
                "title",
                page.get("title"),
                "services",
                services,
                "updatedAt",
                java.time.Instant.now());
    }

    public record Page(String slug, String title, boolean enabled) {}
}
