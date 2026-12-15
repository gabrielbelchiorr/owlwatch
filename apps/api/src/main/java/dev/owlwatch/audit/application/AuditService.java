package dev.owlwatch.audit.application;

import dev.owlwatch.audit.domain.AuditEvent;
import dev.owlwatch.audit.infrastructure.AuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
public class AuditService {
    private final AuditRepository repository;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(UUID organizationId, UUID actorId, String action, UUID resourceId) {
        repository.save(new AuditEvent(organizationId, actorId, action, resourceId));
    }
}
