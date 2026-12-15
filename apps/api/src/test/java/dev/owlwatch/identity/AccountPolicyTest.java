package dev.owlwatch.identity;

import dev.owlwatch.identity.application.AccountPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class AccountPolicyTest {
    @Test
    void normalizesEmailWithoutDefaultLocale() {
        assertThat(AccountPolicy.normalizeEmail("  Gabriel@Example.COM  "))
                .isEqualTo("gabriel@example.com");
    }

    @Test
    void acceptsLongPassphrase() {
        assertThatCode(() -> AccountPolicy.validatePassword("minha frase exclusiva de teste"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12345678901234"})
    void rejectsShortPassword(String password) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AccountPolicy.validatePassword(password));
    }

    @Test
    void rejectsOverlongPassword() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AccountPolicy.validatePassword("a".repeat(65)));
    }

    @Test
    void rejectsUtf8PasswordThatBcryptWouldTruncate() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AccountPolicy.validatePassword("🔒".repeat(20)));
    }
}
