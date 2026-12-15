package dev.owlwatch.shared;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.shared.security.LoginAttemptThrottle;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class LoginAttemptThrottleTest {
    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-09T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void locksAccountAfterLimitRegardlessOfCaseAndUnlocksWhenWindowEnds() {
        var clock = new MutableClock();
        var throttle = new LoginAttemptThrottle(clock, 3, Duration.ofMinutes(15), 100);
        throttle.recordFailure("Alice@Example.test");
        throttle.recordFailure(" alice@example.test ");
        assertThat(throttle.retryAfterSeconds("alice@example.test")).isZero();
        throttle.recordFailure("ALICE@EXAMPLE.TEST");
        assertThat(throttle.retryAfterSeconds("alice@example.test")).isEqualTo(900);
        assertThat(throttle.retryAfterSeconds("bob@example.test")).isZero();
        clock.now = clock.now.plus(Duration.ofMinutes(15));
        assertThat(throttle.retryAfterSeconds("alice@example.test")).isZero();
    }

    @Test
    void failuresDoNotExtendTheLockAndSuccessResetsTheCounter() {
        var clock = new MutableClock();
        var throttle = new LoginAttemptThrottle(clock, 2, Duration.ofMinutes(10), 100);
        throttle.recordFailure("carol@example.test");
        clock.now = clock.now.plus(Duration.ofMinutes(9));
        throttle.recordFailure("carol@example.test");
        throttle.recordFailure("carol@example.test");
        assertThat(throttle.retryAfterSeconds("carol@example.test")).isEqualTo(60);
        throttle.reset("carol@example.test");
        assertThat(throttle.retryAfterSeconds("carol@example.test")).isZero();
    }

    @Test
    void boundedMemoryEvictsOldestInsteadOfBlockingEveryone() {
        var clock = new MutableClock();
        var throttle = new LoginAttemptThrottle(clock, 1, Duration.ofMinutes(10), 2);
        throttle.recordFailure("first@example.test");
        clock.now = clock.now.plusSeconds(1);
        throttle.recordFailure("second@example.test");
        clock.now = clock.now.plusSeconds(1);
        throttle.recordFailure("third@example.test");
        assertThat(throttle.retryAfterSeconds("first@example.test")).isZero();
        assertThat(throttle.retryAfterSeconds("second@example.test")).isPositive();
        assertThat(throttle.retryAfterSeconds("third@example.test")).isPositive();
        assertThat(throttle.retryAfterSeconds(null)).isZero();
    }

    @Test
    void sessionPrincipalNeverPrintsOrStoresPasswordHash() {
        var user =
                new SessionUser(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "Ana",
                        "ana@example.test",
                        Role.ADMIN,
                        "$2a$12$secret-hash",
                        true,
                        4);
        assertThat(user.toString()).doesNotContain("$2a$").doesNotContain("ana@example.test");
        var stored = user.withoutCredentials();
        assertThat(stored.getPassword()).isEmpty();
        assertThat(stored.sessionVersion()).isEqualTo(4);
        assertThat(stored.role()).isEqualTo(Role.ADMIN);
    }
}
