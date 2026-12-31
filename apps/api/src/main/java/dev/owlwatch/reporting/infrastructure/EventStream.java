package dev.owlwatch.reporting.infrastructure;

import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.shared.OperationsChanged;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.*;
import jakarta.servlet.http.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Invalidação em tempo real por organização.
 *
 * <p>O stream não carrega dados de negócio: avisa que algo mudou e o cliente recarrega as consultas
 * autorizadas. Antes, um "refresh" saía a cada 5 s para todos os clientes, mudasse algo ou não,
 * multiplicando consultas de dashboard. Agora o aviso só sai para organizações com mudança
 * confirmada (após o commit), no máximo uma vez a cada {@code DISPATCH_MS}. Um comentário SSE
 * periódico mantém a conexão aberta através do nginx (timeout de leitura de 60 s).
 *
 * <p>Limitação conhecida: o estado é da instância. Com mais de uma réplica, seria necessário um
 * canal compartilhado (por exemplo, LISTEN/NOTIFY do PostgreSQL).
 */
@RestController
public class EventStream {
    static final long DISPATCH_MS = 3000;
    static final long MAX_AGE_MS = 25 * 60 * 1000L;
    static final int MAX_PER_USER = 6;
    private final JdbcTemplate db;
    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private final Set<UUID> changed = ConcurrentHashMap.newKeySet();

    public EventStream(JdbcTemplate db, MeterRegistry metrics) {
        this.db = db;
        metrics.gauge("owlwatch.sse.connections", connections, Map::size);
    }

    private record Connection(
            SessionUser user, SseEmitter emitter, long created, HttpSession session) {}

    @GetMapping(value = "/api/v1/events", produces = "text/event-stream")
    public synchronized SseEmitter open(
            @AuthenticationPrincipal SessionUser user, HttpServletRequest request) {
        // Recarregar a página deixa conexões mortas que só aparecem na próxima escrita: antes de
        // recusar, escreve nas da própria pessoa e libera as que já se foram.
        if (ofUser(user) >= MAX_PER_USER)
            for (var entry : connections.entrySet())
                if (entry.getValue().user().id().equals(user.id()))
                    send(
                            entry.getKey(),
                            entry.getValue(),
                            SseEmitter.event().comment("keep-alive"));
        if (connections.size() >= 500
                || connections.values().stream()
                                .filter(c ->
                                        c.user().organizationId().equals(user.organizationId()))
                                .count()
                        >= 20
                || ofUser(user) >= MAX_PER_USER)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        var emitter = new SseEmitter(MAX_AGE_MS);
        UUID id = UUID.randomUUID();
        connections.put(
                id,
                new Connection(
                        user, emitter, System.currentTimeMillis(), request.getSession(false)));
        emitter.onCompletion(() -> connections.remove(id));
        emitter.onTimeout(() -> connections.remove(id));
        emitter.onError(e -> connections.remove(id));
        try {
            // Primeiro byte imediato: o navegador só considera o stream aberto quando recebe a
            // resposta, e sem mudanças nada mais seria enviado até o keep-alive.
            emitter.send(SseEmitter.event().name("ready").comment("connected"));
        } catch (java.io.IOException closed) {
            connections.remove(id);
        }
        return emitter;
    }

    private long ofUser(SessionUser user) {
        return connections.values().stream().filter(c -> c.user().id().equals(user.id())).count();
    }

    /** Só após o commit: um cliente nunca é avisado de uma mudança revertida. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChange(OperationsChanged event) {
        changed.add(event.organizationId());
    }

    @Scheduled(fixedDelay = DISPATCH_MS)
    public void dispatch() {
        if (changed.isEmpty()) return;
        Set<UUID> organizations = new HashSet<>(changed);
        changed.removeAll(organizations);
        for (var entry : connections.entrySet()) {
            var c = entry.getValue();
            if (!organizations.contains(c.user().organizationId())) continue;
            send(
                    entry.getKey(),
                    c,
                    SseEmitter.event()
                            .name("refresh")
                            .id(Long.toString(System.currentTimeMillis()))
                            .data(Map.of("at", java.time.Instant.now().toString())));
        }
    }

    /**
     * Revalida cada conexão contra o banco (revogação, troca de papel, logout) e envia um
     * keep-alive. Sessões inválidas são encerradas mesmo sem mudanças a notificar.
     */
    @Scheduled(fixedDelay = 15000)
    public void validate() {
        for (var entry : connections.entrySet())
            try {
                var c = entry.getValue();
                var u = c.user();
                boolean valid =
                        Boolean.TRUE.equals(
                                db.queryForObject(
                                        "select exists(select 1 from app_users u join memberships m on m.user_id=u.id where u.id=? and u.enabled and u.session_version=? and m.organization_id=? and m.role=?)",
                                        Boolean.class,
                                        u.id(),
                                        u.sessionVersion(),
                                        u.organizationId(),
                                        u.role().name()));
                if (!valid
                        || c.session() == null
                        || c.session().getAttribute("SPRING_SECURITY_CONTEXT") == null
                        || System.currentTimeMillis() - c.created() > MAX_AGE_MS) {
                    c.emitter().complete();
                    connections.remove(entry.getKey());
                    continue;
                }
                send(entry.getKey(), c, SseEmitter.event().comment("keep-alive"));
            } catch (Exception error) {
                close(entry.getKey(), entry.getValue());
            }
    }

    private void send(UUID id, Connection c, SseEmitter.SseEventBuilder event) {
        try {
            c.emitter().send(event);
        } catch (Exception error) {
            close(id, c);
        }
    }

    private void close(UUID id, Connection c) {
        try {
            c.emitter().complete();
        } catch (Exception ignored) {
            // Conexão já encerrada pelo cliente.
        }
        connections.remove(id);
    }
}
