package dev.owlwatch.identity;

import dev.owlwatch.identity.application.MfaService;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;

class TotpTest {
    @Test
    void matchesRfc6238Sha1VectorsAndRejectsWrongCodes() {
        byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        assertThat(MfaService.totp(secret, 59 / 30)).isEqualTo("287082");
        assertThat(MfaService.totp(secret, 1111111109L / 30)).isEqualTo("081804");
        assertThat(MfaService.totp(secret, 1234567890L / 30)).isEqualTo("005924");
        assertThat(MfaService.matchingStep(secret, "287082", 1)).isEqualTo(1);
        assertThat(MfaService.matchingStep(secret, "invalid", 1)).isEqualTo(-1);
    }
}
