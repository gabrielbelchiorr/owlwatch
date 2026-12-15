package dev.owlwatch.shared;

import dev.owlwatch.shared.security.FixedWindowLimiter;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;

class FixedWindowLimiterTest {
    @Test
    void limitsRequestsAndIsolatesKeys() {
        var limiter = new FixedWindowLimiter(Clock.systemUTC(), 10);
        assertThat(limiter.acquire("alice", 1, Duration.ofMinutes(1)).allowed()).isTrue();
        assertThat(limiter.acquire("alice", 1, Duration.ofMinutes(1)).allowed()).isFalse();
        assertThat(limiter.acquire("bob", 1, Duration.ofMinutes(1)).allowed()).isTrue();
    }

    @Test
    void closesNewKeysWhenCapacityIsReached() {
        var limiter = new FixedWindowLimiter(Clock.systemUTC(), 1);
        limiter.acquire("alice", 1, Duration.ofMinutes(1));
        assertThat(limiter.acquire("bob", 1, Duration.ofMinutes(1)).allowed()).isFalse();
    }

    @Test
    void admitsExactlyLimitUnderConcurrentRequests() throws Exception {
        var limiter = new FixedWindowLimiter(Clock.systemUTC(), 10);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks =
                    IntStream.range(0, 80)
                            .<Callable<Boolean>>mapToObj(i ->
                                    () ->
                                            limiter.acquire("same-ip", 10, Duration.ofMinutes(1))
                                                    .allowed())
                            .toList();
            var results = executor.invokeAll(tasks);
            int allowed = 0;
            for (Future<Boolean> result : results) if (result.get()) allowed++;
            assertThat(allowed).isEqualTo(10);
        }
    }

    @Test
    void resetsExpiredWindowAndReclaimsCapacity() {
        var clock = new MutableClock();
        var limiter = new FixedWindowLimiter(clock, 1);
        limiter.acquire("alice", 1, Duration.ofMinutes(1));
        clock.now = clock.now.plusSeconds(61);
        assertThat(limiter.acquire("bob", 1, Duration.ofMinutes(1)).allowed()).isTrue();
    }

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-02T12:00:00Z");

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
}
