package dev.owlwatch.monitoring.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/v1/services")
public class ServicesController {
    private final ServiceCatalog services;

    public ServicesController(ServiceCatalog services) {
        this.services = services;
    }

    @GetMapping
    public Object list(
            @AuthenticationPrincipal SessionUser user,
            @RequestParam(required = false) String environment,
            @RequestParam(required = false) String status) {
        return services.list(user.organizationId(), environment, status);
    }

    @GetMapping("/pulse")
    public Object pulse(@AuthenticationPrincipal SessionUser user) {
        return services.pulse(user.organizationId());
    }

    @GetMapping("/{id}")
    public Object get(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        return services.get(user.organizationId(), id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public Object create(
            @AuthenticationPrincipal SessionUser user,
            @Valid @RequestBody ServiceCatalog.ServiceInput input) {
        return services.save(user, null, input);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public Object update(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @Valid @RequestBody ServiceCatalog.ServiceInput input) {
        return services.save(user, id, input);
    }

    /** Destrutivo e irreversível: restrito a ADMIN; o registro de auditoria é preservado. */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        services.delete(user, id);
    }

    @PostMapping("/{id}/enabled")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public void enabled(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @RequestBody Enabled input) {
        services.pause(user, id, input.enabled());
    }

    @PostMapping("/{id}/check")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    public void check(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        services.checkNow(user, id);
    }

    /** O token permite enviar sinais em nome da tarefa: não é mostrado a observadores. */
    @GetMapping("/{id}/heartbeat")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public Object heartbeat(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        return services.heartbeat(user.organizationId(), id);
    }

    @GetMapping("/{id}/checks")
    public Object checks(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "24") int hours,
            @RequestParam(defaultValue = "0") int page) {
        return services.history(user.organizationId(), id, hours, page);
    }

    @GetMapping("/{id}/windows")
    public Object windows(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        return services.windows(user.organizationId(), id);
    }

    @PostMapping("/{id}/windows")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public Object window(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @RequestBody Window input) {
        return services.window(
                user, id, input.kind(), input.startsAt(), input.endsAt(), input.reason());
    }

    @DeleteMapping("/{id}/windows/{window}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public void cancel(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @PathVariable UUID window) {
        services.cancelWindow(user, id, window);
    }

    @GetMapping("/{id}/annotations")
    public Object annotations(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        return services.annotations(user.organizationId(), id);
    }

    @PostMapping("/{id}/annotations")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public void annotate(
            @AuthenticationPrincipal SessionUser user,
            @PathVariable UUID id,
            @RequestBody Annotation input) {
        services.annotate(user, id, input.kind(), input.message());
    }

    public record Enabled(boolean enabled) {}

    public record Window(String kind, Instant startsAt, Instant endsAt, String reason) {}

    public record Annotation(String kind, String message) {}
}
