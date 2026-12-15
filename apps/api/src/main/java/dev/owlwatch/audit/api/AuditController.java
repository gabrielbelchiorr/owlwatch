package dev.owlwatch.audit.api;

import dev.owlwatch.audit.infrastructure.AuditRepository;
import dev.owlwatch.identity.domain.UserAccount;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.identity.infrastructure.UserAccountRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {
    private final AuditRepository repository;
    private final UserAccountRepository users;

    public AuditController(AuditRepository repository, UserAccountRepository users) {
        this.repository = repository;
        this.users = users;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public AuditPage list(
            @AuthenticationPrincipal SessionUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new IllegalArgumentException("Paginação inválida.");
        var events =
                repository.findByOrganizationIdOrderByOccurredAtDescIdDesc(
                        user.organizationId(), PageRequest.of(page, size));
        // Nome do ator em uma consulta por página (sem N+1); a página já é do tenant.
        Map<UUID, String> names =
                users
                        .findAllById(
                                events.stream()
                                        .map(e -> e.getActorId())
                                        .filter(Objects::nonNull)
                                        .collect(Collectors.toSet()))
                        .stream()
                        .collect(
                                Collectors.toMap(
                                        UserAccount::getId, UserAccount::getDisplayName));
        return new AuditPage(
                events.stream()
                        .map(e ->
                                new AuditItem(
                                        e.getId(),
                                        e.getActorId(),
                                        names.get(e.getActorId()),
                                        e.getAction(),
                                        e.getResourceId(),
                                        e.getOccurredAt()))
                        .toList(),
                page,
                size,
                events.getTotalElements());
    }

    public record AuditItem(
            UUID id,
            UUID actorId,
            String actorName,
            String action,
            UUID resourceId,
            Instant occurredAt) {}

    public record AuditPage(List<AuditItem> items, int page, int size, long total) {}
}
