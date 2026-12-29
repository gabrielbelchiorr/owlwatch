package dev.owlwatch.notifications.infrastructure;

import dev.owlwatch.notifications.application.AlertChannels;
import dev.owlwatch.shared.security.SecretCipher;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;

/**
 * Entrega dos canais, com o mesmo padrão da outbox de e-mail: claim com {@code SKIP LOCKED}, lease,
 * espera crescente e entrega pelo menos uma vez.
 */
@Component
public class ChannelDispatcher {
    static final int MAX_ATTEMPTS = 6;

    /** Cada envio leva no máximo 8 s, então o lote cabe com folga no lease de 120 s. */
    private static final int BATCH = 10;

    private final JdbcTemplate db;
    private final ChannelSender sender;
    private final SecretCipher cipher;
    private final MeterRegistry metrics;
    private final String base;
    private final boolean enabled;

    public ChannelDispatcher(
            JdbcTemplate db,
            ChannelSender sender,
            SecretCipher cipher,
            MeterRegistry metrics,
            @Value("${owlwatch.public-base-url}") String base,
            @Value("${owlwatch.channels-enabled}") boolean enabled) {
        this.db = db;
        this.sender = sender;
        this.cipher = cipher;
        this.metrics = metrics;
        this.base = base;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${owlwatch.channel-delay-ms:3000}")
    public void dispatch() {
        if (!enabled) return;
        UUID lease = UUID.randomUUID();
        var jobs =
                db.queryForList(
                        "with jobs as (select id from channel_outbox where status='PENDING' and next_attempt_at<=now() and (lease_until is null or lease_until<now()) order by next_attempt_at for update skip locked limit "
                                + BATCH
                                + ") update channel_outbox o set lease_token=?,lease_until=now()+interval '120 seconds' from jobs,alert_channels c where o.id=jobs.id and c.id=o.channel_id returning o.id,o.severity,o.title,o.message,o.link_path,o.attempts,c.kind,c.url_secret",
                        lease);
        for (var job : jobs) {
            var result = deliver(job);
            if (result.sent())
                db.update(
                        "update channel_outbox set status='SENT',sent_at=now(),attempts=attempts+1,lease_until=null,lease_token=null where id=? and lease_token=?",
                        job.get("id"),
                        lease);
            else {
                int attempts = ((Number) job.get("attempts")).intValue() + 1;
                db.update(
                        "update channel_outbox set attempts=?,status=?,next_attempt_at=now()+make_interval(secs=>?),lease_until=null,lease_token=null where id=? and lease_token=?",
                        attempts,
                        result.permanent() || attempts >= MAX_ATTEMPTS ? "FAILED" : "PENDING",
                        Math.max(result.retryAfterSeconds(), 10L << attempts),
                        job.get("id"),
                        lease);
            }
            metrics.counter(
                            "owlwatch.channel.deliveries",
                            "outcome",
                            result.sent() ? "sent" : "failed")
                    .increment();
        }
    }

    private ChannelSender.Delivery deliver(Map<String, Object> job) {
        String url;
        try {
            url =
                    new String(
                            cipher.decrypt((String) job.get("url_secret"), AlertChannels.PURPOSE),
                            StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException keyChanged) {
            return new ChannelSender.Delivery(false, true, 0);
        }
        String link = (String) job.get("link_path");
        return sender.send(
                (String) job.get("kind"),
                URI.create(url),
                (String) job.get("severity"),
                (String) job.get("title"),
                (String) job.get("message"),
                link.isEmpty() ? "" : base + link);
    }
}
