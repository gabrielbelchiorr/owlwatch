package dev.owlwatch.identity.infrastructure;

import dev.owlwatch.identity.domain.Membership;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {
    Optional<Membership> findFirstByUserIdOrderByIdAsc(UUID userId);
}
