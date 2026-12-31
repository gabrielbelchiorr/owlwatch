package dev.owlwatch.dependencies.api;

import dev.owlwatch.dependencies.application.Dependencies;
import dev.owlwatch.identity.infrastructure.SessionUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dependencies")
public class DependenciesController {
    private final Dependencies dependencies;

    public DependenciesController(Dependencies dependencies) {
        this.dependencies = dependencies;
    }

    @GetMapping
    public Object list(@AuthenticationPrincipal SessionUser user) {
        return dependencies.list(user.organizationId());
    }

    @PutMapping("/{provider}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void watch(@AuthenticationPrincipal SessionUser user, @PathVariable String provider) {
        dependencies.watch(user, provider);
    }

    @DeleteMapping("/{provider}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unwatch(@AuthenticationPrincipal SessionUser user, @PathVariable String provider) {
        dependencies.unwatch(user, provider);
    }
}
