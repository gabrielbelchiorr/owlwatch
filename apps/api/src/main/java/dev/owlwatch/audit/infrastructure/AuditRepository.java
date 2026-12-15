package dev.owlwatch.audit.infrastructure;

import dev.owlwatch.audit.domain.AuditEvent;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface AuditRepository extends JpaRepository<AuditEvent, UUID> {
    Page<AuditEvent> findByOrganizationIdOrderByOccurredAtDescIdDesc(
            UUID organizationId, Pageable pageable);
}
