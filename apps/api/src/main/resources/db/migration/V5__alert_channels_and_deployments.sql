-- V5: canais de alerta (Discord/Slack), deploys informados pelo CI e link nas notificações.
ALTER TABLE notifications ADD COLUMN link_path VARCHAR(200) NOT NULL DEFAULT '';

-- A URL de um webhook é uma credencial: quem a possui publica no canal. Fica cifrada (AES-GCM).
CREATE TABLE alert_channels (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL REFERENCES organizations(id),
 kind VARCHAR(16) NOT NULL CHECK (kind IN ('DISCORD','SLACK')),
 name VARCHAR(60) NOT NULL, url_secret TEXT NOT NULL,
 minimum_severity VARCHAR(16) NOT NULL DEFAULT 'WARNING' CHECK (minimum_severity IN ('WARNING','CRITICAL')),
 created_by UUID NOT NULL REFERENCES app_users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE (organization_id,id)
);
CREATE TABLE channel_outbox (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, channel_id UUID NOT NULL,
 delivery_key VARCHAR(240) NOT NULL UNIQUE, severity VARCHAR(16) NOT NULL,
 title VARCHAR(200) NOT NULL, message TEXT NOT NULL, link_path VARCHAR(200) NOT NULL DEFAULT '',
 attempts INTEGER NOT NULL DEFAULT 0,
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','FAILED')),
 next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(), lease_until TIMESTAMPTZ, lease_token UUID,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), sent_at TIMESTAMPTZ,
 FOREIGN KEY (organization_id,channel_id) REFERENCES alert_channels(organization_id,id) ON DELETE CASCADE
);
CREATE INDEX channel_pending_idx ON channel_outbox(next_attempt_at) WHERE status='PENDING';
CREATE INDEX channel_recent_idx ON channel_outbox(channel_id,created_at DESC);

-- Token de máquina para o CI registrar deploys. Só o hash é guardado.
CREATE TABLE integration_tokens (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL REFERENCES organizations(id),
 name VARCHAR(60) NOT NULL, token_hash VARCHAR(64) NOT NULL UNIQUE,
 created_by UUID NOT NULL REFERENCES app_users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 last_used_at TIMESTAMPTZ, revoked_at TIMESTAMPTZ
);
CREATE INDEX integration_tokens_org_idx ON integration_tokens(organization_id);

-- Anotações passam a aceitar origem automática (sem usuário) e a versão publicada.
ALTER TABLE service_annotations ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE service_annotations ADD COLUMN version VARCHAR(100);
CREATE INDEX annotations_service_time_idx ON service_annotations(organization_id,service_id,occurred_at DESC);
