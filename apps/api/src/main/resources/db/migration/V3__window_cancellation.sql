ALTER TABLE service_windows ADD COLUMN cancelled_at TIMESTAMPTZ;
CREATE INDEX active_windows_idx ON service_windows(organization_id,service_id,ends_at) WHERE cancelled_at IS NULL;
