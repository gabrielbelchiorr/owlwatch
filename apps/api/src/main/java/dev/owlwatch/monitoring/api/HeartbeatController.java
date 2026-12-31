package dev.owlwatch.monitoring.api;

import dev.owlwatch.monitoring.application.CheckCoordinator;
import dev.owlwatch.shared.security.FixedWindowLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;

/**
 * Sinal de vida de tarefas agendadas. Aceita GET e POST para caber em qualquer cron ({@code curl
 * URL}); o token na URL é a única credencial e só permite enviar o sinal.
 */
@RestController
@RequestMapping("/api/v1/ping/{token:[A-Za-z0-9_-]{43}}")
public class HeartbeatController {
    private final CheckCoordinator coordinator;
    private final FixedWindowLimiter limiter;

    public HeartbeatController(CheckCoordinator coordinator, Clock clock) {
        this.coordinator = coordinator;
        this.limiter = new FixedWindowLimiter(clock, 10_000);
    }

    @RequestMapping(method = {RequestMethod.GET, RequestMethod.POST})
    public String alive(@PathVariable String token) {
        return signal(token, true);
    }

    @RequestMapping(
            value = "/fail",
            method = {RequestMethod.GET, RequestMethod.POST})
    public String failed(@PathVariable String token) {
        return signal(token, false);
    }

    private String signal(String token, boolean success) {
        if (!limiter.acquire(token, 30, Duration.ofMinutes(1)).allowed())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        if (!coordinator.heartbeat(token, success))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return "ok";
    }
}
