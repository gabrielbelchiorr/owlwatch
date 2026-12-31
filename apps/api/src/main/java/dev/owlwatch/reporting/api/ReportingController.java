package dev.owlwatch.reporting.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.reporting.application.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reporting")
public class ReportingController {
    private final ReportingService reporting;
    private final UptimeReports uptime;

    public ReportingController(ReportingService reporting, UptimeReports uptime) {
        this.uptime = uptime;
        this.reporting = reporting;
    }

    @GetMapping("/dashboard")
    public Object dashboard(
            @AuthenticationPrincipal SessionUser u,
            @RequestParam(defaultValue = "24") int hours,
            @RequestParam(required = false) String environment,
            @RequestParam(required = false) String status) {
        return reporting.dashboard(u.organizationId(), hours, environment, status);
    }

    @GetMapping("/uptime")
    public Object uptime(
            @AuthenticationPrincipal SessionUser u, @RequestParam(defaultValue = "30") int days) {
        return uptime.summary(u.organizationId(), days);
    }

    @GetMapping("/services/{id}")
    public Object service(
            @AuthenticationPrincipal SessionUser u,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "24") int hours) {
        return reporting.service(u.organizationId(), id, hours);
    }

    @GetMapping("/services/{id}/availability")
    public Object availability(
            @AuthenticationPrincipal SessionUser u,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "30") int days) {
        return reporting.availability(u.organizationId(), id, days);
    }

    @GetMapping("/services/{id}/hourly")
    public Object hourly(@AuthenticationPrincipal SessionUser u, @PathVariable UUID id) {
        return reporting.hourly(u.organizationId(), id);
    }
}
