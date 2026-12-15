package dev.owlwatch.identity.domain;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "memberships")
public class Membership {
    @Id private UUID id;

    @Column(nullable = false)
    private UUID organizationId;

    @Column(nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    protected Membership() {}

    public Membership(UUID organizationId, UUID userId, Role role) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.userId = userId;
        this.role = role;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public Role getRole() {
        return role;
    }
}
