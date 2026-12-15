package dev.owlwatch.notifications.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class MailDispatcher {
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final String from;

    public MailDispatcher(
            JdbcTemplate db,
            JavaMailSender mail,
            MeterRegistry metrics,
            @Value("${owlwatch.mail-enabled:false}") boolean enabled,
            @Value("${owlwatch.mail-from:owlwatch@example.test}") String from) {
        this.db = db;
        this.mail = mail;
        this.metrics = metrics;
        this.enabled = enabled;
        this.from = from;
        // Backlog e falhas definitivas viram sinais operacionais, não só linhas no banco.
        metrics.gauge(
                "owlwatch.mail.outbox.pending",
                db,
                jdbc -> count(jdbc, "select count(*) from mail_outbox where status='PENDING'"));
        metrics.gauge(
                "owlwatch.mail.outbox.oldest.pending.seconds",
                db,
                jdbc ->
                        count(
                                jdbc,
                                "select coalesce(extract(epoch from now()-min(created_at)),0) from mail_outbox where status='PENDING'"));
    }

    private static double count(JdbcTemplate jdbc, String sql) {
        try {
            Number value = jdbc.queryForObject(sql, Number.class);
            return value == null ? 0 : value.doubleValue();
        } catch (RuntimeException unavailable) {
            return Double.NaN;
        }
    }

    @Scheduled(fixedDelayString = "${owlwatch.mail-delay-ms:5000}")
    public void dispatch() {
        if (!enabled) return;
        UUID lease = UUID.randomUUID();
        var jobs =
                db.queryForList(
                        "with jobs as (select id from mail_outbox where status='PENDING' and next_attempt_at<=now() and (lease_until is null or lease_until<now()) order by next_attempt_at for update skip locked limit 20) update mail_outbox m set lease_token=?,lease_until=now()+interval '120 seconds' from jobs where m.id=jobs.id returning m.*",
                        lease);
        for (var job : jobs) {
            try {
                var message = new SimpleMailMessage();
                message.setFrom(from);
                message.setTo((String) job.get("recipient"));
                message.setSubject((String) job.get("subject"));
                message.setText((String) job.get("body"));
                mail.send(message);
                db.update(
                        "update mail_outbox set status='SENT',sent_at=now(),body='',lease_until=null,lease_token=null where id=? and lease_token=?",
                        job.get("id"),
                        lease);
                metrics.counter("owlwatch.mail.deliveries", "outcome", "sent").increment();
            } catch (Exception error) {
                int attempts = ((Number) job.get("attempts")).intValue() + 1;
                db.update(
                        "update mail_outbox set attempts=?,status=?,next_attempt_at=now()+make_interval(secs=>?),lease_until=null,lease_token=null where id=? and lease_token=?",
                        attempts,
                        attempts >= 5 ? "FAILED" : "PENDING",
                        Math.min(3600, 30 * (1 << attempts)),
                        job.get("id"),
                        lease);
                metrics.counter("owlwatch.mail.deliveries", "outcome", "failed").increment();
            }
        }
    }
}
