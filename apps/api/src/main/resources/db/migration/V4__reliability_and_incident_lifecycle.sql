-- V4: retenção, consultas por serviço, semântica dos contadores e ciclo de vida de incidentes.
-- Incremental e não destrutiva. Em uma tabela check_results já grande, prefira criar o índice
-- manualmente com CREATE INDEX CONCURRENTLY antes de aplicar (Flyway executa em transação).

-- A retenção remove por checked_at sem filtrar organização; sem este índice cada lote fazia
-- varredura completa da tabela.
CREATE INDEX IF NOT EXISTS checks_checked_at_idx ON check_results(checked_at);

-- Histórico de incidentes por serviço (exclusão de serviço, relatórios, reabertura).
CREATE INDEX IF NOT EXISTS incidents_service_idx ON incidents(organization_id, service_id, opened_at DESC);

COMMENT ON COLUMN monitored_services.failures IS 'Checagens consecutivas com outcome FAILED';
COMMENT ON COLUMN monitored_services.degraded IS 'Checagens consecutivas não saudáveis (DEGRADED ou FAILED)';
COMMENT ON COLUMN monitored_services.successes IS 'Checagens consecutivas HEALTHY';

-- Origem do incidente: incidentes abertos manualmente (relato de cliente, problema que a checagem
-- não enxerga) não são resolvidos automaticamente por checagens saudáveis.
ALTER TABLE incidents ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'AUTOMATIC'
    CHECK (source IN ('AUTOMATIC', 'MANUAL'));
-- Quantas vezes o incidente foi reaberto por nova falha logo após a recuperação (flapping).
ALTER TABLE incidents ADD COLUMN reopened_count INTEGER NOT NULL DEFAULT 0 CHECK (reopened_count >= 0);
