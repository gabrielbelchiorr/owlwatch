package dev.owlwatch.dependencies.application;

import dev.owlwatch.dependencies.infrastructure.StatusFeed;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.*;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** Serviços de terceiros dos quais a equipe depende: "é o meu site ou é o provedor?". */
@Service
public class Dependencies {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate db;
    private final StatusFeed feed;
    private final NotificationService notifications;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public Dependencies(
            JdbcTemplate db,
            StatusFeed feed,
            NotificationService notifications,
            ApplicationEventPublisher events,
            TransactionTemplate tx,
            @Value("${owlwatch.engine-enabled:true}") boolean enabled) {
        this.db = db;
        this.feed = feed;
        this.notifications = notifications;
        this.events = events;
        this.tx = tx;
        this.enabled = enabled;
    }

    /** O catálogo inteiro, com o estado conhecido e se a organização acompanha cada um. */
    public List<Map<String, Object>> list(UUID org) {
        var watched =
                new HashSet<>(
                        db.queryForList(
                                "select provider from dependency_watches where organization_id=?",
                                String.class,
                                org));
        var known = new HashMap<Object, Map<String, Object>>();
        for (var row :
                db.query(
                        "select provider,indicator,description,incidents::text as incidents,checked_at,changed_at from provider_status",
                        Rows.MAP)) known.put(row.get("provider"), row);
        return Provider.ALL.stream()
                .map(provider -> {
                    var item = new LinkedHashMap<String, Object>();
                    item.put("id", provider.id());
                    item.put("name", provider.name());
                    item.put("category", provider.category());
                    item.put("page", provider.page());
                    item.put("watched", watched.contains(provider.id()));
                    // Só quem é acompanhado é atualizado; o resto poderia mostrar um estado velho.
                    var status = watched.contains(provider.id()) ? known.get(provider.id()) : null;
                    if (status != null) {
                        for (String key :
                                List.of("indicator", "description", "checkedAt", "changedAt"))
                            item.put(key, status.get(key));
                        item.put("incidents", JSON.readTree((String) status.get("incidents")));
                    }
                    return (Map<String, Object>) item;
                })
                .toList();
    }

    public void watch(SessionUser user, String id) {
        var provider =
                Provider.find(id).orElseThrow(() -> new RuleViolation("Provedor desconhecido."));
        db.update(
                "insert into dependency_watches(organization_id,provider) values (?,?) on conflict do nothing",
                user.organizationId(),
                id);
        refresh(provider);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    public void unwatch(SessionUser user, String id) {
        db.update(
                "delete from dependency_watches where organization_id=? and provider=?",
                user.organizationId(),
                id);
        events.publishEvent(new OperationsChanged(user.organizationId()));
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 20000)
    void tick() {
        if (enabled) refreshDue();
    }

    public void refreshDue() {
        for (String id :
                db.queryForList(
                        "select w.provider from (select distinct provider from dependency_watches) w left join provider_status s on s.provider=w.provider where s.checked_at is null or s.checked_at<now()-interval '5 minutes' order by s.checked_at nulls first limit 10",
                        String.class)) Provider.find(id).ifPresent(this::refresh);
    }

    private void refresh(Provider provider) {
        var found = feed.read(provider);
        if (found.isEmpty()) return;
        var now = found.get();
        tx.executeWithoutResult(status -> {
            var previous =
                    db.queryForList(
                            "select indicator from provider_status where provider=? for update",
                            String.class,
                            provider.id());
            db.update(
                    "insert into provider_status(provider,indicator,description,incidents,checked_at) values (?,?,?,?::jsonb,now()) on conflict(provider) do update set changed_at=case when provider_status.indicator=excluded.indicator then provider_status.changed_at else now() end,indicator=excluded.indicator,description=excluded.description,incidents=excluded.incidents,checked_at=excluded.checked_at",
                    provider.id(),
                    now.indicator(),
                    now.description(),
                    now.incidents());
            // A primeira leitura só estabelece o ponto de partida.
            if (previous.isEmpty() || StatusFeed.troubled(previous.getFirst()) == now.troubled())
                return;
            String key = provider.id() + ":status:" + UUID.randomUUID();
            for (UUID org :
                    db.queryForList(
                            "select organization_id from dependency_watches where provider=?",
                            UUID.class,
                            provider.id())) {
                notifications.announce(
                        org,
                        key,
                        now.troubled() ? "WARNING" : "RECOVERED",
                        now.troubled()
                                ? provider.name() + " informa um problema"
                                : provider.name() + " voltou ao normal",
                        now.troubled()
                                ? "A página oficial diz: " + now.description() + "."
                                : "A página oficial não aponta mais problemas.",
                        "/dependencies");
                events.publishEvent(new OperationsChanged(org));
            }
        });
    }
}
