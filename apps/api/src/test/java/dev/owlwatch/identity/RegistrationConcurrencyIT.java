package dev.owlwatch.identity;

import dev.owlwatch.identity.application.*;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
class RegistrationConcurrencyIT extends DatabaseTestSupport {
    @Autowired RegistrationService registration;
    @Autowired JdbcTemplate jdbc;

    @Test
    void concurrentSignupsCreateOneCompleteAccountWithoutOrphanOrganization() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        long before = jdbc.queryForObject("select count(*) from organizations", Long.class);
        var start = new CountDownLatch(1);
        Callable<Boolean> signup =
                () -> {
                    start.await();
                    try {
                        registration.register(
                                "Concurrent user",
                                email,
                                "uma frase exclusiva concorrente",
                                "Concurrency Lab");
                        return true;
                    } catch (AccountConflictException | DataIntegrityViolationException expected) {
                        return false;
                    }
                };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(signup);
            var b = executor.submit(signup);
            start.countDown();
            assertThat(List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("select count(*) from organizations", Long.class))
                .isEqualTo(before + 1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from memberships m join app_users u on u.id=m.user_id where u.email=?",
                                Integer.class,
                                email))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from audit_events a join app_users u on u.id=a.actor_id where u.email=?",
                                Integer.class,
                                email))
                .isEqualTo(1);
    }
}
