ALTER TABLE app_users ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE app_users ADD COLUMN session_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE app_users ADD COLUMN mfa_secret TEXT;
ALTER TABLE app_users ADD COLUMN mfa_enabled BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE app_users ADD COLUMN mfa_last_step BIGINT NOT NULL DEFAULT -1;

CREATE TABLE monitored_services (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL REFERENCES organizations(id),
 name VARCHAR(100) NOT NULL, description VARCHAR(1000) NOT NULL DEFAULT '',
 endpoint VARCHAR(2048) NOT NULL, environment VARCHAR(32) NOT NULL,
 owner_name VARCHAR(100) NOT NULL DEFAULT '', tags VARCHAR(250) NOT NULL DEFAULT '',
 criticality VARCHAR(16) NOT NULL CHECK (criticality IN ('LOW','MEDIUM','HIGH')),
 interval_seconds INTEGER NOT NULL CHECK (interval_seconds BETWEEN 5 AND 3600),
 timeout_ms INTEGER NOT NULL CHECK (timeout_ms BETWEEN 500 AND 10000),
 latency_threshold_ms INTEGER NOT NULL CHECK (latency_threshold_ms BETWEEN 1 AND 10000),
 expected_status INTEGER NOT NULL CHECK (expected_status BETWEEN 200 AND 299),
 expected_content VARCHAR(200) NOT NULL DEFAULT '', runbook TEXT NOT NULL DEFAULT '',
 slo_target DOUBLE PRECISION NOT NULL DEFAULT 99.0 CHECK (slo_target BETWEEN 90 AND 99.99),
 enabled BOOLEAN NOT NULL DEFAULT true, public_visible BOOLEAN NOT NULL DEFAULT false,
 status VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN', failures INTEGER NOT NULL DEFAULT 0,
 degraded INTEGER NOT NULL DEFAULT 0, successes INTEGER NOT NULL DEFAULT 0,
 next_check_at TIMESTAMPTZ NOT NULL DEFAULT now(), last_check_at TIMESTAMPTZ,
 lease_token UUID, lease_until TIMESTAMPTZ, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE (organization_id,id)
);
CREATE INDEX service_schedule_idx ON monitored_services(next_check_at) WHERE enabled;
CREATE INDEX services_org_idx ON monitored_services(organization_id,created_at);
CREATE TABLE check_results (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, service_id UUID NOT NULL,
 scheduled_at TIMESTAMPTZ NOT NULL, checked_at TIMESTAMPTZ NOT NULL, http_status INTEGER,
 latency_ms BIGINT, outcome VARCHAR(24) NOT NULL, error_code VARCHAR(50), certificate_expires_at TIMESTAMPTZ, slo_eligible BOOLEAN NOT NULL DEFAULT true,
 FOREIGN KEY (organization_id,service_id) REFERENCES monitored_services(organization_id,id),
 UNIQUE (service_id,scheduled_at)
);
CREATE INDEX checks_service_time_idx ON check_results(organization_id,service_id,checked_at DESC);
CREATE TABLE incidents (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, service_id UUID NOT NULL,
 status VARCHAR(20) NOT NULL CHECK (status IN ('OPEN','ACKNOWLEDGED','RESOLVED')),
 severity VARCHAR(20) NOT NULL CHECK (severity IN ('WARNING','CRITICAL')),
 title VARCHAR(200) NOT NULL, opened_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 acknowledged_at TIMESTAMPTZ, acknowledged_by UUID REFERENCES app_users(id),
 assigned_to UUID REFERENCES app_users(id), resolved_at TIMESTAMPTZ,
 resolution_note TEXT NOT NULL DEFAULT '', postmortem TEXT NOT NULL DEFAULT '',
 FOREIGN KEY (organization_id,service_id) REFERENCES monitored_services(organization_id,id),
 UNIQUE(organization_id,id)
);
CREATE UNIQUE INDEX incident_one_active ON incidents(service_id) WHERE status <> 'RESOLVED';
CREATE INDEX incident_org_idx ON incidents(organization_id,opened_at DESC);
CREATE TABLE incident_events (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, incident_id UUID NOT NULL,
 actor_id UUID REFERENCES app_users(id), event_type VARCHAR(40) NOT NULL,
 message TEXT NOT NULL, occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY (organization_id,incident_id) REFERENCES incidents(organization_id,id)
);
CREATE INDEX incident_events_idx ON incident_events(organization_id,incident_id,occurred_at);
CREATE TABLE service_windows (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, service_id UUID NOT NULL,
 kind VARCHAR(16) NOT NULL CHECK (kind IN ('MAINTENANCE','SILENCE')),
 starts_at TIMESTAMPTZ NOT NULL, ends_at TIMESTAMPTZ NOT NULL,
 reason VARCHAR(500) NOT NULL, actor_id UUID NOT NULL REFERENCES app_users(id),
 CHECK (ends_at > starts_at),
 FOREIGN KEY (organization_id,service_id) REFERENCES monitored_services(organization_id,id)
);
CREATE INDEX windows_service_idx ON service_windows(organization_id,service_id,ends_at);
CREATE TABLE service_annotations (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL, service_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES app_users(id), kind VARCHAR(16) NOT NULL,
 message VARCHAR(1000) NOT NULL, occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY (organization_id,service_id) REFERENCES monitored_services(organization_id,id)
);
CREATE TABLE notification_preferences (
 organization_id UUID NOT NULL REFERENCES organizations(id), user_id UUID NOT NULL REFERENCES app_users(id),
 email_enabled BOOLEAN NOT NULL DEFAULT false, minimum_severity VARCHAR(16) NOT NULL DEFAULT 'WARNING',
 PRIMARY KEY (organization_id,user_id)
);
CREATE TABLE notifications (
 id UUID PRIMARY KEY, organization_id UUID NOT NULL REFERENCES organizations(id), user_id UUID NOT NULL REFERENCES app_users(id),
 event_key VARCHAR(180) NOT NULL, severity VARCHAR(16) NOT NULL, title VARCHAR(200) NOT NULL,
 message TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(), read_at TIMESTAMPTZ,
 UNIQUE (user_id,event_key)
);
CREATE INDEX notifications_user_idx ON notifications(organization_id,user_id,created_at DESC);
CREATE TABLE mail_outbox (
 id UUID PRIMARY KEY, organization_id UUID REFERENCES organizations(id), user_id UUID REFERENCES app_users(id),
 delivery_key VARCHAR(200) NOT NULL UNIQUE, recipient VARCHAR(254) NOT NULL, subject VARCHAR(200) NOT NULL,
 body TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(), lease_until TIMESTAMPTZ, lease_token UUID,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), sent_at TIMESTAMPTZ
);
CREATE INDEX mail_pending_idx ON mail_outbox(next_attempt_at) WHERE status = 'PENDING';
CREATE TABLE identity_tokens (
 id UUID PRIMARY KEY, user_id UUID REFERENCES app_users(id), organization_id UUID REFERENCES organizations(id),
 token_hash VARCHAR(64) NOT NULL UNIQUE, purpose VARCHAR(16) NOT NULL,
 email VARCHAR(254), role VARCHAR(16), expires_at TIMESTAMPTZ NOT NULL, used_at TIMESTAMPTZ,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE mfa_recovery_codes (
 user_id UUID NOT NULL REFERENCES app_users(id), code_hash VARCHAR(64) NOT NULL, used_at TIMESTAMPTZ,
 PRIMARY KEY(user_id,code_hash)
);
CREATE TABLE hourly_metrics (
 organization_id UUID NOT NULL, service_id UUID NOT NULL, hour TIMESTAMPTZ NOT NULL,
 total BIGINT NOT NULL, healthy BIGINT NOT NULL, failures BIGINT NOT NULL,
 latency_total BIGINT NOT NULL, latency_count BIGINT NOT NULL, latency_buckets JSONB NOT NULL,
 FOREIGN KEY (organization_id,service_id) REFERENCES monitored_services(organization_id,id),
 PRIMARY KEY(service_id,hour)
);
CREATE TABLE public_pages (
 organization_id UUID PRIMARY KEY REFERENCES organizations(id), slug VARCHAR(60) NOT NULL UNIQUE,
 title VARCHAR(100) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT false
);
