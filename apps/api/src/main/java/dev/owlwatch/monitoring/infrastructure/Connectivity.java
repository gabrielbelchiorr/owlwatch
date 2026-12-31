package dev.owlwatch.monitoring.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.net.*;
import java.util.List;

/**
 * Diferencia "o site caiu" de "a internet deste computador caiu".
 *
 * <p>Abre uma conexão TCP, sem enviar dados, com dois servidores de DNS públicos. Só declara queda
 * local se eles já responderam alguma vez: em uma rede que os bloqueia, a proteção fica desligada em
 * vez de esconder falhas reais.
 */
@Component
public class Connectivity {
    private static final List<String> REFERENCES = List.of("1.1.1.1", "8.8.8.8");
    private static final long CACHE_MS = 5000;
    private final boolean enabled;
    private boolean seenOnline;
    private boolean online = true;
    private long checkedAt;

    public Connectivity(
            @Value("${owlwatch.connectivity-check:true}") boolean configured,
            @Value("${owlwatch.engine-enabled:true}") boolean engine) {
        this.enabled = configured && engine;
    }

    @Scheduled(fixedDelay = 60000)
    void refresh() {
        offline();
    }

    public synchronized boolean offline() {
        if (!enabled) return false;
        long now = System.currentTimeMillis();
        if (now - checkedAt >= CACHE_MS) {
            online = REFERENCES.stream().anyMatch(this::reachable);
            seenOnline |= online;
            checkedAt = System.currentTimeMillis();
        }
        return seenOnline && !online;
    }

    boolean reachable(String address) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, 443), 1500);
            return true;
        } catch (IOException unreachable) {
            return false;
        }
    }
}
