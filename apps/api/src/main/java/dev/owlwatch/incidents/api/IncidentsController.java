package dev.owlwatch.incidents.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.incidents.application.IncidentService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/incidents")
public class IncidentsController {
    private final IncidentService incidents;

    public IncidentsController(IncidentService incidents) {
        this.incidents = incidents;
    }

    @GetMapping
    public Object list(
            @AuthenticationPrincipal SessionUser u,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page) {
        return incidents.list(u.organizationId(), status, page);
    }

    @GetMapping("/{id}")
    public Object get(@AuthenticationPrincipal SessionUser u, @PathVariable UUID id) {
        return incidents.get(u.organizationId(), id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Object open(@AuthenticationPrincipal SessionUser u, @RequestBody Manual input) {
        return incidents.open(
                u, input.serviceId(), input.severity(), input.title(), input.message());
    }

    @PostMapping("/{id}/actions")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public void action(
            @AuthenticationPrincipal SessionUser u,
            @PathVariable UUID id,
            @RequestBody Action input) {
        incidents.act(u, id, input.action(), input.message(), input.assigneeId());
    }

    public record Action(String action, String message, UUID assigneeId) {}

    public record Manual(UUID serviceId, String severity, String title, String message) {}
}
