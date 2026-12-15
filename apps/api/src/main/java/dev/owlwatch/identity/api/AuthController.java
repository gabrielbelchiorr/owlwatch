package dev.owlwatch.identity.api;

import dev.owlwatch.identity.application.RegistrationService;
import dev.owlwatch.identity.infrastructure.OrganizationRepository;
import dev.owlwatch.identity.infrastructure.SessionUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final RegistrationService registration;
    private final OrganizationRepository organizations;
    private final boolean registrationEnabled;

    public AuthController(
            RegistrationService registration,
            OrganizationRepository organizations,
            @Value("${owlwatch.registration-enabled:false}") boolean registrationEnabled) {
        this.registration = registration;
        this.organizations = organizations;
        this.registrationEnabled = registrationEnabled;
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/register")
    public ResponseEntity<RegisteredUser> register(
            @Valid @RequestBody RegistrationRequest request) {
        if (!registrationEnabled)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cadastro desabilitado");
        var user =
                registration.register(
                        request.displayName(),
                        request.email(),
                        request.password(),
                        request.organizationName());
        return ResponseEntity.status(HttpStatus.CREATED).body(new RegisteredUser(user.getId()));
    }

    @GetMapping("/me")
    public CurrentUser me(@AuthenticationPrincipal SessionUser user) {
        String name = organizations.findById(user.organizationId()).orElseThrow().getName();
        return new CurrentUser(
                user.id(),
                user.displayName(),
                user.email(),
                user.organizationId(),
                name,
                user.role().name(),
                dev.owlwatch.shared.DemoAccounts.readOnly(user.id()));
    }

    public record CsrfResponse(String headerName, String token) {}

    public record RegisteredUser(UUID id) {}

    public record CurrentUser(
            UUID id,
            String displayName,
            String email,
            UUID organizationId,
            String organizationName,
            String role,
            boolean readOnly) {}

    public record RegistrationRequest(
            @NotBlank @Size(min = 2, max = 100) String displayName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 15, max = 64) String password,
            @NotBlank @Size(min = 2, max = 100) String organizationName) {}
}
