package dev.owlwatch.monitoring.application;

import dev.owlwatch.monitoring.infrastructure.DomainRegistry;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.time.*;
import java.util.*;

/**
 * Consulta uma vez por dia o vencimento do domínio dos sites monitorados e avisa com antecedência.
 */
@Component
public class DomainWatch {
    static final List<Integer> WARNING_DAYS = List.of(1, 7, 14, 30);
    private final JdbcTemplate db;
    private final DomainRegistry registry;
    private final NotificationService notifications;
    private final Clock clock;
    private final boolean enabled;

    public DomainWatch(
            JdbcTemplate db,
            DomainRegistry registry,
            NotificationService notifications,
            Clock clock,
            @Value("${owlwatch.engine-enabled:true}") boolean enabled) {
        this.db = db;
        this.registry = registry;
        this.notifications = notifications;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 15000)
    void tick() {
        if (enabled) refresh();
    }

    public void refresh() {
        for (var row :
                db.queryForList(
                        "select id,organization_id,name,endpoint from monitored_services where enabled and endpoint like 'http%' and (domain_checked_at is null or domain_checked_at<now()-interval '24 hours') order by domain_checked_at nulls first limit 5")) {
            var found = registry.find(URI.create((String) row.get("endpoint")).getHost());
            // Sem resposta, mantém o último vencimento conhecido.
            db.update(
                    "update monitored_services set domain_checked_at=now(),domain_name=coalesce(?,domain_name),domain_expires_at=coalesce(?,domain_expires_at) where id=? and endpoint=?",
                    found.map(DomainRegistry.Registration::domain).orElse(null),
                    found.map(f -> Rows.time(f.expiresAt())).orElse(null),
                    row.get("id"),
                    row.get("endpoint"));
            found.ifPresent(f -> warn(row, f));
        }
    }

    private void warn(Map<String, Object> row, DomainRegistry.Registration domain) {
        long days = Duration.between(clock.instant(), domain.expiresAt()).toDays();
        // A chave inclui o marco e o vencimento: um aviso por marco, e outro ciclo após renovar.
        WARNING_DAYS.stream()
                .filter(limit -> days <= limit)
                .findFirst()
                .ifPresent(limit ->
                        notifications.publish(
                                (UUID) row.get("organization_id"),
                                (UUID) row.get("id"),
                                row.get("id") + ":domain:" + domain.expiresAt() + ":" + limit,
                                limit <= 7 ? "CRITICAL" : "WARNING",
                                "Domínio perto de vencer: " + domain.domain(),
                                (days < 0
                                                ? "O registro venceu"
                                                : "Faltam " + days + " dias para o vencimento")
                                        + ". Renove no registrador para o site não sair do ar."));
    }
}
