package dev.owlwatch.monitoring.infrastructure;

import dev.owlwatch.monitoring.application.CheckCoordinator;
import dev.owlwatch.monitoring.domain.ProbeResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.concurrent.*;

@Component
public class MonitoringEngine {
    private static final Logger log = LoggerFactory.getLogger(MonitoringEngine.class);
    static final int CONCURRENCY = 8;
    private final CheckCoordinator coordinator;
    private final SafeHttpProbe probe;
    private final MeterRegistry metrics;
    private final Connectivity connectivity;
    private final boolean enabled;
    private final Semaphore permits = new Semaphore(CONCURRENCY);
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile long lastTick = System.currentTimeMillis();

    /** Não reivindica novas checagens (desligamento em andamento). */
    private volatile boolean draining;

    /** Checagens foram interrompidas: seus resultados não descrevem o serviço. */
    private volatile boolean aborting;

    public MonitoringEngine(
            CheckCoordinator coordinator,
            SafeHttpProbe probe,
            MeterRegistry metrics,
            Connectivity connectivity,
            @Value("${owlwatch.engine-enabled:true}") boolean enabled) {
        this.coordinator = coordinator;
        this.probe = probe;
        this.metrics = metrics;
        this.connectivity = connectivity;
        this.enabled = enabled;
        metrics.gauge("owlwatch.engine.inflight", permits, p -> CONCURRENCY - p.availablePermits());
        metrics.gauge(
                "owlwatch.engine.tick.age.seconds",
                this,
                e -> Math.max(0, System.currentTimeMillis() - e.lastTick) / 1000.0);
    }

    @Scheduled(fixedDelayString = "${owlwatch.engine-delay-ms:1000}")
    public void tick() {
        if (!enabled || draining) return;
        lastTick = System.currentTimeMillis();
        try {
            for (var task : coordinator.claim(permits.availablePermits())) {
                if (!permits.tryAcquire()) {
                    coordinator.release(task);
                    continue;
                }
                try {
                    workers.submit(() -> run(task));
                } catch (RejectedExecutionException closing) {
                    permits.release();
                    coordinator.release(task);
                }
            }
        } catch (Exception e) {
            log.warn("scheduler_failed type={}", e.getClass().getSimpleName());
            metrics.counter("owlwatch.engine.errors").increment();
        }
    }

    private void run(CheckCoordinator.Task task) {
        try {
            long started = System.nanoTime();
            var result =
                    probe.check(
                            task.endpoint(),
                            task.timeout(),
                            task.threshold(),
                            task.expected(),
                            task.content(),
                            task.contentAbsent());
            // Sem internet neste computador, todos os sites pareceriam fora do ar ao mesmo tempo.
            if (result.networkFailure()
                    && !task.endpoint().equals("demo:checkout")
                    && connectivity.offline()) result = ProbeResult.failure("LOCAL_NETWORK");
            String outcome;
            if (!recordable(result, aborting)) {
                // Um problema do próprio motor não pode abrir incidente nem consumir o SLO do
                // cliente: devolve o lease e reagenda a checagem.
                coordinator.release(task);
                outcome = "INTERNAL_DISCARDED";
            } else {
                outcome = coordinator.complete(task, result) ? result.outcome() : "STALE_DISCARDED";
            }
            metrics.counter("owlwatch.checks", "outcome", outcome).increment();
            Timer.builder("owlwatch.check.duration")
                    .description("Duração total da checagem, incluindo DNS e TLS")
                    .tag("outcome", outcome)
                    .publishPercentileHistogram()
                    .register(metrics)
                    .record(Duration.ofNanos(System.nanoTime() - started));
        } catch (Exception e) {
            log.warn("check_processing_failed type={}", e.getClass().getSimpleName());
            metrics.counter("owlwatch.engine.errors").increment();
        } finally {
            permits.release();
        }
    }

    /** Resultado só vira amostra quando descreve o serviço, não o estado do Owlwatch. */
    static boolean recordable(ProbeResult result, boolean aborting) {
        return !result.internal() && !aborting;
    }

    @Scheduled(fixedDelay = 60000)
    public void reminders() {
        if (enabled && !draining)
            try {
                coordinator.reminders();
            } catch (Exception e) {
                log.warn("reminders_failed");
            }
    }

    /**
     * Desligamento gracioso: para de reivindicar, espera as checagens em andamento (o timeout
     * máximo é 10 s) e só então interrompe. Checagens interrompidas são descartadas, não gravadas
     * como falha. Este bean é destruído antes do {@link SafeHttpProbe}, do qual depende.
     */
    @jakarta.annotation.PreDestroy
    void close() {
        draining = true;
        workers.shutdown();
        try {
            if (!workers.awaitTermination(12, TimeUnit.SECONDS)) abort();
        } catch (InterruptedException e) {
            abort();
            Thread.currentThread().interrupt();
        }
    }

    private void abort() {
        aborting = true;
        workers.shutdownNow();
    }
}
