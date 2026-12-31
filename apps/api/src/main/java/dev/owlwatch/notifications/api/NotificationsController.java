package dev.owlwatch.notifications.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationsController {
    private final NotificationService service;
    private final JdbcTemplate db;

    public NotificationsController(NotificationService service, JdbcTemplate db) {
        this.service = service;
        this.db = db;
    }

    @GetMapping
    public Object list(@AuthenticationPrincipal SessionUser u) {
        return service.list(u.organizationId(), u.id());
    }

    @PostMapping("/{id}/read")
    public void read(@AuthenticationPrincipal SessionUser u, @PathVariable UUID id) {
        service.read(u.organizationId(), u.id(), id);
    }

    @PostMapping("/read-all")
    public void readAll(@AuthenticationPrincipal SessionUser u) {
        service.readAll(u.organizationId(), u.id());
    }

    @GetMapping("/preferences")
    public Object preferences(@AuthenticationPrincipal SessionUser u) {
        return service.preferences(u.organizationId(), u.id());
    }

    @PutMapping("/preferences")
    public void save(@AuthenticationPrincipal SessionUser u, @RequestBody Preference input) {
        service.preferences(
                u.organizationId(),
                u.id(),
                input.emailEnabled(),
                input.minimumSeverity(),
                input.weeklySummary() == null || input.weeklySummary());
    }

    @GetMapping("/deliveries")
    @PreAuthorize("hasRole('ADMIN')")
    public Object deliveries(@AuthenticationPrincipal SessionUser u) {
        return db.query(
                "select id,subject,status,attempts,created_at,sent_at from mail_outbox where organization_id=? order by created_at desc limit 100",
                Rows.MAP,
                u.organizationId());
    }

    public record Preference(boolean emailEnabled, String minimumSeverity, Boolean weeklySummary) {}
}
