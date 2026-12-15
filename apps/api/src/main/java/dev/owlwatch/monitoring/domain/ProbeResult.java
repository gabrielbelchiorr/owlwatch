package dev.owlwatch.monitoring.domain;

import java.time.Instant;
import java.util.Set;

public record ProbeResult(
        Integer httpStatus,
        Long latencyMs,
        String outcome,
        String errorCode,
        Instant certificateExpiresAt) {
    /**
     * Falhas do próprio Owlwatch (fila do probe cheia, cancelamento no desligamento). Não dizem nada
     * sobre o serviço monitorado e nunca devem virar amostra, contar para incidente ou para o SLO.
     */
    private static final Set<String> INTERNAL = Set.of("PROBE_CAPACITY", "CANCELLED");

    public boolean healthy() {
        return "HEALTHY".equals(outcome);
    }

    public boolean degraded() {
        return "DEGRADED".equals(outcome);
    }

    public boolean internal() {
        return errorCode != null && INTERNAL.contains(errorCode);
    }

    public static ProbeResult failure(String code) {
        return new ProbeResult(null, null, "FAILED", code, null);
    }
}
