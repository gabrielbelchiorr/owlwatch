package dev.owlwatch.notifications.application;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.shared.persistence.Rows;
import dev.owlwatch.shared.security.SecretCipher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Canais de alerta da equipe: Discord, Slack, Google Chat, Telegram e celular (ntfy).
 *
 * <p>A URL precisa casar com o formato oficial de cada provedor. Não é um webhook genérico de
 * propósito: com host e caminho fixos, o recurso não abre uma nova porta para SSRF.
 */
@Service
public class AlertChannels {
    public static final String PURPOSE = "alert-channel";
    static final int MAX_CHANNELS = 5;
    private static final Map<String, Pattern> URLS =
            Map.of(
                    "DISCORD",
                    Pattern.compile(
                            "https://(?:discord|discordapp)\\.com/api/webhooks/[0-9]{15,25}/[A-Za-z0-9_-]{30,120}"),
                    "SLACK",
                    Pattern.compile(
                            "https://hooks\\.slack\\.com/services/[A-Z0-9]{6,20}/[A-Z0-9]{6,20}/[A-Za-z0-9]{12,64}"),
                    "NTFY",
                    Pattern.compile("https://ntfy\\.sh/[A-Za-z0-9_-]{12,64}"),
                    "TELEGRAM",
                    Pattern.compile(
                            "https://api\\.telegram\\.org/bot[0-9]{6,15}:[A-Za-z0-9_-]{30,60}/sendMessage\\?chat_id=(?:-?[0-9]{1,20}|@[A-Za-z0-9_]{5,32})"),
                    "GOOGLE_CHAT",
                    Pattern.compile(
                            "https://chat\\.googleapis\\.com/v1/spaces/[A-Za-z0-9_-]{5,40}/messages\\?key=[A-Za-z0-9_-]{20,80}&token=[A-Za-z0-9_%=-]{20,120}"));
    private final JdbcTemplate db;
    private final SecretCipher cipher;
    private final AuditService audit;

    public AlertChannels(JdbcTemplate db, SecretCipher cipher, AuditService audit) {
        this.db = db;
        this.cipher = cipher;
        this.audit = audit;
    }

    public static boolean validUrl(String kind, String url) {
        var pattern = kind == null ? null : URLS.get(kind);
        return pattern != null && url != null && pattern.matcher(url).matches();
    }

    /** Nunca devolve a URL: quem a tem pode publicar no canal. */
    public List<Map<String, Object>> list(UUID org) {
        return db.query(
                "select c.id,c.kind,c.name,c.minimum_severity,c.created_at,o.status as last_status,o.created_at as last_delivery_at from alert_channels c left join lateral (select status,created_at from channel_outbox where channel_id=c.id order by created_at desc limit 1) o on true where c.organization_id=? order by c.created_at",
                Rows.MAP,
                org);
    }

    @Transactional
    public Map<String, Object> create(
            SessionUser user, String kind, String name, String url, String severity) {
        if (!cipher.available())
            throw new RuleViolation(
                    "Canais precisam da chave de criptografia configurada pelo operador (OWLWATCH_MFA_KEY).");
        String clean = name == null ? "" : name.strip();
        if (clean.length() < 2 || clean.length() > 60)
            throw new RuleViolation("Informe um nome de 2 a 60 caracteres para o canal.");
        String address = url == null ? "" : url.strip();
        if (!validUrl(kind, address))
            throw new RuleViolation(
                    "Endereço inválido. Confira os dados e copie o endereço completo gerado pelo serviço.");
        if (severity == null || !Set.of("WARNING", "CRITICAL").contains(severity))
            throw new RuleViolation("Severidade inválida.");
        db.queryForObject(
                "select id from organizations where id=? for update",
                UUID.class,
                user.organizationId());
        if (db.queryForObject(
                        "select count(*) from alert_channels where organization_id=?",
                        Integer.class,
                        user.organizationId())
                >= MAX_CHANNELS) throw new RuleViolation("Limite de 5 canais por organização.");
        UUID id = UUID.randomUUID();
        db.update(
                "insert into alert_channels(id,organization_id,kind,name,url_secret,minimum_severity,created_by) values (?,?,?,?,?,?,?)",
                id,
                user.organizationId(),
                kind,
                clean,
                cipher.encrypt(address.getBytes(StandardCharsets.UTF_8), PURPOSE),
                severity,
                user.id());
        audit.record(user.organizationId(), user.id(), "ALERT_CHANNEL_CREATED", id);
        return Map.of("id", id);
    }

    @Transactional
    public void delete(SessionUser user, UUID id) {
        int deleted =
                db.update(
                        "delete from alert_channels where organization_id=? and id=?",
                        user.organizationId(),
                        id);
        if (deleted == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.record(user.organizationId(), user.id(), "ALERT_CHANNEL_REMOVED", id);
    }

    /** Enfileira uma mensagem de teste pelo mesmo caminho dos alertas reais. */
    @Transactional
    public void test(SessionUser user, UUID id) {
        if (db.queryForList(
                        "select id from alert_channels where organization_id=? and id=? for update",
                        user.organizationId(),
                        id)
                .isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select exists(select 1 from channel_outbox where channel_id=? and delivery_key like '%:test:%' and created_at>now()-interval '10 seconds')",
                        Boolean.class, id)))
            throw new RuleViolation("Aguarde alguns segundos antes de enviar outro teste.");
        db.update(
                "insert into channel_outbox(id,organization_id,channel_id,delivery_key,severity,title,message) values (?,?,?,?,'TEST','Teste do Owlwatch','Este canal vai receber os alertas da sua equipe.')",
                UUID.randomUUID(),
                user.organizationId(),
                id,
                id + ":test:" + UUID.randomUUID());
    }

    /** Chamado na transação que cria a notificação: alerta e entrega são gravados juntos. */
    void enqueue(UUID org, String key, String severity, String title, String message, String link) {
        db.update(
                "insert into channel_outbox(id,organization_id,channel_id,delivery_key,severity,title,message,link_path) select gen_random_uuid(),organization_id,id,id::text||':'||?,?,?,?,? from alert_channels where organization_id=? and (minimum_severity='WARNING' or ?) on conflict(delivery_key) do nothing",
                key,
                severity,
                title,
                message,
                link,
                org,
                Set.of("CRITICAL", "RECOVERED").contains(severity));
    }
}
