package dev.owlwatch.notifications.application;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class NotificationService {
    private final JdbcTemplate db;
    private final AlertChannels channels;
    private final String base;

    public NotificationService(
            JdbcTemplate db,
            AlertChannels channels,
            @Value("${owlwatch.public-base-url}") String base) {
        this.db = db;
        this.channels = channels;
        this.base = base;
    }

    @Transactional
    public void publish(
            UUID org, UUID service, String key, String severity, String title, String message) {
        publish(org, service, key, severity, title, message, "/services/" + service);
    }

    @Transactional
    public void publish(
            UUID org,
            UUID service,
            String key,
            String severity,
            String title,
            String message,
            String link) {
        boolean muted =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                "select exists(select 1 from service_windows where organization_id=? and service_id=? and cancelled_at is null and starts_at<=now() and ends_at>now())",
                                Boolean.class,
                                org,
                                service));
        if (!muted) announce(org, key, severity, title, message, link);
    }

    /** Aviso da organização, sem um serviço que possa estar silenciado. */
    @Transactional
    public void announce(
            UUID org, String key, String severity, String title, String message, String link) {
        String subject = title.length() <= 200 ? title : title.substring(0, 199) + "…";
        var recipients =
                db.queryForList(
                        "select u.id,u.email,u.email_verified,coalesce(p.email_enabled,false) as email_enabled,coalesce(p.minimum_severity,'WARNING') as minimum_severity from memberships m join app_users u on u.id=m.user_id left join notification_preferences p on p.user_id=u.id and p.organization_id=m.organization_id where m.organization_id=? and u.enabled and (?<>'INFO' or coalesce(p.weekly_summary,true))",
                        org,
                        severity);
        if (recipients.isEmpty()) return;
        channels.enqueue(org, key, severity, subject, message, link);
        for (var recipient : recipients) {
            if ("CRITICAL".equals(recipient.get("minimum_severity"))
                    && !severity.equals("CRITICAL")
                    && !severity.equals("RECOVERED")) continue;
            UUID user = (UUID) recipient.get("id");
            int added =
                    db.update(
                            "insert into notifications(id,organization_id,user_id,event_key,severity,title,message,link_path) values (?,?,?,?,?,?,?,?) on conflict(user_id,event_key) do nothing",
                            UUID.randomUUID(),
                            org,
                            user,
                            key,
                            severity,
                            subject,
                            message,
                            link);
            if (added > 0
                    && Boolean.TRUE.equals(recipient.get("email_enabled"))
                    && Boolean.TRUE.equals(recipient.get("email_verified")))
                queueMail(
                        org,
                        user,
                        key + ":" + user,
                        (String) recipient.get("email"),
                        subject,
                        message + "\n\nAbrir no Owlwatch: " + base + link);
        }
    }

    @Transactional
    public void queueMail(
            UUID org, UUID user, String key, String recipient, String subject, String body) {
        db.update(
                "insert into mail_outbox(id,organization_id,user_id,delivery_key,recipient,subject,body) values (?,?,?,?,?,?,?) on conflict(delivery_key) do nothing",
                UUID.randomUUID(),
                org,
                user,
                key,
                recipient,
                subject,
                body);
    }

    public Object list(UUID org, UUID user) {
        return db.query(
                "select id,severity,title,message,link_path,created_at,read_at from notifications where organization_id=? and user_id=? order by created_at desc limit 100",
                Rows.MAP,
                org,
                user);
    }

    public void read(UUID org, UUID user, UUID id) {
        db.update(
                "update notifications set read_at=coalesce(read_at,now()) where organization_id=? and user_id=? and id=?",
                org,
                user,
                id);
    }

    public void readAll(UUID org, UUID user) {
        db.update(
                "update notifications set read_at=now() where organization_id=? and user_id=? and read_at is null",
                org,
                user);
    }

    public Object preferences(UUID org, UUID user) {
        var rows =
                db.query(
                        "select email_enabled,minimum_severity,weekly_summary from notification_preferences where organization_id=? and user_id=?",
                        Rows.MAP,
                        org,
                        user);
        return rows.isEmpty()
                ? Map.of("emailEnabled", false, "minimumSeverity", "WARNING", "weeklySummary", true)
                : rows.getFirst();
    }

    public void preferences(UUID org, UUID user, boolean email, String severity, boolean weekly) {
        if (!Set.of("WARNING", "CRITICAL").contains(severity))
            throw new RuleViolation("Severidade inválida.");
        if (email
                && !Boolean.TRUE.equals(
                        db.queryForObject(
                                "select email_verified from app_users where id=?",
                                Boolean.class,
                                user)))
            throw new RuleViolation("Confirme seu e-mail antes de ativar envios.");
        db.update(
                "insert into notification_preferences(organization_id,user_id,email_enabled,minimum_severity,weekly_summary) values (?,?,?,?,?) on conflict(organization_id,user_id) do update set email_enabled=excluded.email_enabled,minimum_severity=excluded.minimum_severity,weekly_summary=excluded.weekly_summary",
                org,
                user,
                email,
                severity,
                weekly);
    }
}
