package dev.owlwatch.identity.infrastructure;

import dev.owlwatch.identity.application.AccountPolicy;
import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountUserDetailsService implements UserDetailsService {
    private final UserAccountRepository users;
    private final MembershipRepository memberships;

    public AccountUserDetailsService(
            UserAccountRepository users, MembershipRepository memberships) {
        this.users = users;
        this.memberships = memberships;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        var user =
                users.findByEmail(AccountPolicy.normalizeEmail(username))
                        .orElseThrow(() -> new UsernameNotFoundException("Credenciais inválidas"));
        var membership =
                memberships
                        .findFirstByUserIdOrderByIdAsc(user.getId())
                        .orElseThrow(() -> new UsernameNotFoundException("Credenciais inválidas"));
        return new SessionUser(
                user.getId(),
                membership.getOrganizationId(),
                user.getDisplayName(),
                user.getEmail(),
                membership.getRole(),
                user.getPasswordHash(),
                user.isEnabled(),
                user.getSessionVersion());
    }
}
