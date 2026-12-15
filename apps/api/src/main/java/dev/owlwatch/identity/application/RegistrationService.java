package dev.owlwatch.identity.application;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.domain.*;
import dev.owlwatch.identity.infrastructure.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private final UserAccountRepository users;
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    private final PasswordEncoder passwords;
    private final AuditService audit;

    public RegistrationService(
            UserAccountRepository users,
            OrganizationRepository organizations,
            MembershipRepository memberships,
            PasswordEncoder passwords,
            AuditService audit) {
        this.users = users;
        this.organizations = organizations;
        this.memberships = memberships;
        this.passwords = passwords;
        this.audit = audit;
    }

    @Transactional
    public UserAccount register(
            String displayName, String email, String password, String organizationName) {
        AccountPolicy.validatePassword(password);
        String normalizedEmail = AccountPolicy.normalizeEmail(email);
        if (users.existsByEmail(normalizedEmail)) throw new AccountConflictException();
        Organization organization = organizations.save(new Organization(organizationName.strip()));
        UserAccount user =
                users.saveAndFlush(
                        new UserAccount(
                                displayName.strip(), normalizedEmail, passwords.encode(password)));
        memberships.save(new Membership(organization.getId(), user.getId(), Role.ADMIN));
        audit.record(organization.getId(), user.getId(), "ACCOUNT_REGISTERED", user.getId());
        return user;
    }
}
