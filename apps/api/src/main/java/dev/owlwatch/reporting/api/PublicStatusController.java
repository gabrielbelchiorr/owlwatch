package dev.owlwatch.reporting.api;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.reporting.application.PublicStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.util.*;

@RestController
public class PublicStatusController {
    private final JdbcTemplate db;
    private final PublicStatus status;
    private final AuditService audit;

    public PublicStatusController(JdbcTemplate db, PublicStatus status, AuditService audit) {
        this.db = db;
        this.status = status;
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

    @GetMapping("/api/v1/status-page/posts")
    @PreAuthorize("hasRole('ADMIN')")
    public Object posts(@AuthenticationPrincipal SessionUser u) {
        return status.posts(u.organizationId());
    }

    @PostMapping("/api/v1/status-page/posts")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Object publish(@AuthenticationPrincipal SessionUser u, @RequestBody Post input) {
        return status.publish(u, input.title(), input.message());
    }

    @DeleteMapping("/api/v1/status-page/posts/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal SessionUser u, @PathVariable UUID id) {
        status.remove(u, id);
    }

    @GetMapping("/api/v1/public/status/{slug}")
    public Object status(@PathVariable String slug) {
        return status.view(slug);
    }

    @GetMapping(
            value = "/api/v1/public/status/{slug}/feed.xml",
            produces = "application/rss+xml;charset=UTF-8")
    public String feed(@PathVariable String slug) {
        return status.feed(slug);
    }

    @GetMapping(
            value = "/api/v1/public/status/{slug}/badge.svg",
            produces = "image/svg+xml;charset=UTF-8")
    public String badge(@PathVariable String slug) {
        return status.badge(slug);
    }

    public record Post(String title, String message) {}

    public record Page(String slug, String title, boolean enabled) {}
}
