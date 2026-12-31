-- V7: novos canais, avisos na página pública, resumo semanal e status de serviços de terceiros.
ALTER TABLE alert_channels DROP CONSTRAINT alert_channels_kind_check;
ALTER TABLE alert_channels ADD CONSTRAINT alert_channels_kind_check
    CHECK (kind IN ('DISCORD','SLACK','NTFY','TELEGRAM','GOOGLE_CHAT'));

CREATE TABLE status_posts (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL REFERENCES organizations(id),
 title VARCHAR(120) NOT NULL, message VARCHAR(2000) NOT NULL,
 created_by UUID NOT NULL REFERENCES app_users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX status_posts_org_idx ON status_posts(organization_id,created_at DESC);

ALTER TABLE notification_preferences ADD COLUMN weekly_summary BOOLEAN NOT NULL DEFAULT true;

-- O status de um provedor é público e igual para todos; só a escolha de acompanhar é da organização.
CREATE TABLE provider_status (
 provider VARCHAR(40) PRIMARY KEY, indicator VARCHAR(16) NOT NULL,
 description VARCHAR(300) NOT NULL DEFAULT '', incidents JSONB NOT NULL DEFAULT '[]',
 checked_at TIMESTAMPTZ NOT NULL, changed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE dependency_watches (
 organization_id UUID NOT NULL REFERENCES organizations(id), provider VARCHAR(40) NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), PRIMARY KEY (organization_id,provider)
);
