package dev.owlwatch.audit.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_events")
public class AuditEvent {
    @Id private UUID id;

    @Column(nullable = false)
    private UUID organizationId;

    private UUID actorId;

    @Column(nullable = false, length = 80)
    private String action;

    @Column(nullable = false)
    private UUID resourceId;

    @Column(nullable = false, updatable = false)
    private Instant occurredAt;

    protected AuditEvent() {}

    public AuditEvent(UUID organizationId, UUID actorId, String action, UUID resourceId) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.actorId = actorId;
        this.action = action;
        this.resourceId = resourceId;
        this.occurredAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getActorId() {
        return actorId;
    }

    public String getAction() {
        return action;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
