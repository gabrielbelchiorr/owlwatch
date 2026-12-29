package dev.owlwatch.changes.api;

import dev.owlwatch.changes.application.ChangeLog;
import dev.owlwatch.identity.infrastructure.SessionUser;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
public class ChangesController {
    private final ChangeLog changes;

    public ChangesController(ChangeLog changes) {
        this.changes = changes;
    }

    /** Chamado pelo CI. A autorização vem só do token Bearer; cookies de sessão são ignorados. */
    @PostMapping("/api/v1/ingest/deployments")
    public ResponseEntity<Object> deployment(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody Deployment input) {
        String token =
                header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? header.substring(7).strip()
                        : null;
        var result =
                changes.register(token, input.serviceId(), input.version(), input.description());
        return ResponseEntity.status(
                        Boolean.TRUE.equals(result.get("duplicate"))
                                ? HttpStatus.OK
                                : HttpStatus.CREATED)
                .body(result);
    }

    @GetMapping("/api/v1/integrations/tokens")
    @PreAuthorize("hasRole('ADMIN')")
    public Object tokens(@AuthenticationPrincipal SessionUser user) {
        return changes.tokens(user.organizationId());
    }

    @PostMapping("/api/v1/integrations/tokens")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Object create(@AuthenticationPrincipal SessionUser user, @RequestBody NewToken input) {
        return changes.createToken(user, input.name());
    }

    @DeleteMapping("/api/v1/integrations/tokens/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        changes.revokeToken(user, id);
    }

    public record Deployment(UUID serviceId, String version, String description) {}

    public record NewToken(String name) {}
}
