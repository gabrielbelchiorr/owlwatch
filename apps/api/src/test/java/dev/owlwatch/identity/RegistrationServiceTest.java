package dev.owlwatch.identity;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.application.*;
import dev.owlwatch.identity.domain.*;
import dev.owlwatch.identity.infrastructure.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceTest {
    @Mock UserAccountRepository users;
    @Mock OrganizationRepository organizations;
    @Mock MembershipRepository memberships;
    @Mock PasswordEncoder passwords;
    @Mock AuditService audit;
    @InjectMocks RegistrationService service;

    @Test
    void duplicateEmailDoesNotCreateOrganizationOrHashPassword() {
        when(users.existsByEmail("gabriel@example.com")).thenReturn(true);
        assertThatThrownBy(() ->
                        service.register(
                                "Gabriel",
                                "Gabriel@Example.com",
                                "frase exclusiva para testes",
                                "Team"))
                .isInstanceOf(AccountConflictException.class);
        verifyNoInteractions(organizations, memberships, passwords, audit);
    }

    @Test
    void registrationHashesPasswordAndUsesAdminOnlyInNewOrganization() {
        when(organizations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(passwords.encode("frase exclusiva para testes")).thenReturn("$encoded");
        var user =
                service.register(
                        " Gabriel ",
                        "Gabriel@Example.com",
                        "frase exclusiva para testes",
                        " Team ");
        assertThat(user.getEmail()).isEqualTo("gabriel@example.com");
        assertThat(user.getPasswordHash()).isEqualTo("$encoded");
        var membership = ArgumentCaptor.forClass(Membership.class);
        verify(memberships).save(membership.capture());
        assertThat(membership.getValue().getRole()).isEqualTo(Role.ADMIN);
        verify(audit)
                .record(
                        membership.getValue().getOrganizationId(),
                        user.getId(),
                        "ACCOUNT_REGISTERED",
                        user.getId());
    }
}
