package dev.owlwatch.monitoring.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.monitoring.infrastructure.*;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.security.FixedWindowLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.net.URI;
import java.time.*;
import java.util.*;

/** Verificação avulsa: "está fora do ar ou é só aqui?". Não grava nada. */
@RestController
public class ToolsController {
    private static final int TIMEOUT_MS = 8000;
    private final SafeHttpProbe probe;
    private final Connectivity connectivity;
    private final DomainRegistry domains;
    private final FixedWindowLimiter limiter;

    public ToolsController(
            SafeHttpProbe probe, Connectivity connectivity, DomainRegistry domains, Clock clock) {
        this.probe = probe;
        this.connectivity = connectivity;
        this.domains = domains;
        this.limiter = new FixedWindowLimiter(clock, 10_000);
    }

    @PostMapping("/api/v1/tools/check")
    public Object check(@AuthenticationPrincipal SessionUser user, @RequestBody Target input) {
        if (!limiter.acquire(user.id().toString(), 20, Duration.ofMinutes(1)).allowed())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        String target = normalize(input.target());
        probe.validate(target);
        int expected =
                input.expectedStatus() == null ? SafeHttpProbe.ANY_SUCCESS : input.expectedStatus();
        String content = input.expectedContent() == null ? "" : input.expectedContent().strip();
        ProbeResult result =
                probe.check(
                        target,
                        TIMEOUT_MS,
                        TIMEOUT_MS,
                        expected,
                        content,
                        "ABSENT".equals(input.contentMode()));
        if (result.networkFailure() && connectivity.offline())
            result = ProbeResult.failure("LOCAL_NETWORK");
        var output = new LinkedHashMap<String, Object>();
        output.put("target", target);
        output.put("checkedAt", Instant.now());
        output.put("up", result.healthy() || result.degraded());
        output.put("result", result);
        return output;
    }

    @GetMapping("/api/v1/tools/domain")
    public Object domain(@AuthenticationPrincipal SessionUser user, @RequestParam String host) {
        if (!limiter.acquire("domain:" + user.id(), 20, Duration.ofMinutes(1)).allowed())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        if (!host.matches("[a-z0-9.-]{4,253}")) throw new RuleViolation("Domínio inválido.");
        probe.validate("https://" + host);
        return domains.find(host)
                .<Object>map(d -> d)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** Aceita o que se digita na barra do navegador: "exemplo.com" vira https://exemplo.com. */
    static String normalize(String value) {
        String text = value == null ? "" : value.strip();
        if (text.equals(SafeHttpProbe.HEARTBEAT) || text.isEmpty())
            throw new RuleViolation("Informe o endereço de um site.");
        if (!text.matches("(?i)[a-z][a-z0-9+.-]*://.*") && !text.equals("demo:checkout"))
            text = "https://" + text;
        try {
            var uri = URI.create(text);
            if (uri.getHost() != null)
                text =
                        text.replaceFirst(
                                java.util.regex.Pattern.quote(uri.getHost()),
                                uri.getHost().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            // A política devolve a mensagem adequada.
        }
        return text;
    }

    public record Target(
            String target, Integer expectedStatus, String expectedContent, String contentMode) {}
}
