-- V6: heartbeat, TCP e DNS, confirmação configurável, tempos por etapa, evidência da falha e domínio.
-- O tipo do monitor vem do endpoint: http(s)://, tcp://host:porta, dns://host/TIPO ou "heartbeat".
ALTER TABLE monitored_services DROP CONSTRAINT monitored_services_interval_seconds_check;
ALTER TABLE monitored_services ADD CONSTRAINT monitored_services_interval_seconds_check
    CHECK (interval_seconds BETWEEN 5 AND 2678400);
ALTER TABLE monitored_services DROP CONSTRAINT monitored_services_expected_status_check;
ALTER TABLE monitored_services ADD CONSTRAINT monitored_services_expected_status_check
    CHECK (expected_status BETWEEN 100 AND 599);
ALTER TABLE monitored_services
    ADD COLUMN content_mode VARCHAR(16) NOT NULL DEFAULT 'CONTAINS' CHECK (content_mode IN ('CONTAINS','ABSENT')),
    ADD COLUMN failure_threshold INTEGER NOT NULL DEFAULT 3 CHECK (failure_threshold BETWEEN 1 AND 10),
    ADD COLUMN grace_seconds INTEGER NOT NULL DEFAULT 300 CHECK (grace_seconds BETWEEN 0 AND 86400),
    ADD COLUMN heartbeat_token VARCHAR(64) UNIQUE,
    ADD COLUMN domain_name VARCHAR(253),
    ADD COLUMN domain_expires_at TIMESTAMPTZ,
    ADD COLUMN domain_checked_at TIMESTAMPTZ;
ALTER TABLE check_results
    ADD COLUMN dns_ms INTEGER, ADD COLUMN connect_ms INTEGER,
    ADD COLUMN tls_ms INTEGER, ADD COLUMN first_byte_ms INTEGER;
-- Resposta observada na abertura (cabeçalhos seguros e início do corpo), só em texto.
ALTER TABLE incidents ADD COLUMN evidence TEXT NOT NULL DEFAULT '';
