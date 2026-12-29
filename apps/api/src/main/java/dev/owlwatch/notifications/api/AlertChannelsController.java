package dev.owlwatch.notifications.api;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.AlertChannels;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications/channels")
@PreAuthorize("hasRole('ADMIN')")
public class AlertChannelsController {
    private final AlertChannels channels;

    public AlertChannelsController(AlertChannels channels) {
        this.channels = channels;
    }

    @GetMapping
    public Object list(@AuthenticationPrincipal SessionUser user) {
        return channels.list(user.organizationId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Object create(@AuthenticationPrincipal SessionUser user, @RequestBody Channel input) {
        return channels.create(
                user, input.kind(), input.name(), input.url(), input.minimumSeverity());
    }

    @PostMapping("/{id}/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void test(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        channels.test(user, id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionUser user, @PathVariable UUID id) {
        channels.delete(user, id);
    }

    public record Channel(String kind, String name, String url, String minimumSeverity) {
        /** O padrão de record imprimiria a URL, que é uma credencial. */
        @Override
        public String toString() {
            return "Channel[kind=" + kind + "]";
        }
    }
}
