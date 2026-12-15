package dev.owlwatch.identity.infrastructure;

import dev.owlwatch.identity.domain.Role;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public record SessionUser(
        UUID id,
        UUID organizationId,
        String displayName,
        String email,
        Role role,
        String passwordHash,
        boolean enabled,
        long sessionVersion)
        implements UserDetails, Serializable {
    public SessionUser(
            UUID id,
            UUID organizationId,
            String displayName,
            String email,
            Role role,
            String passwordHash,
            boolean enabled) {
        this(id, organizationId, displayName, email, role, passwordHash, enabled, 0);
    }

    /** Cópia para armazenar na sessão: o hash da senha só é usado durante a autenticação. */
    public SessionUser withoutCredentials() {
        return new SessionUser(
                id, organizationId, displayName, email, role, "", enabled, sessionVersion);
    }

    /** O toString gerado para records incluiria o hash e o e-mail em logs de depuração. */
    @Override
    public String toString() {
        return "SessionUser[id=" + id + ", organizationId=" + organizationId + ", role=" + role + "]";
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
