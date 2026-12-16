-- Deliveries are now tracked one row per event (event x subscription): retries of the
-- same delivery update the row in place, keyed by the stable event id.
ALTER TABLE webhook_event_logs ADD COLUMN event_type VARCHAR(255);
ALTER TABLE webhook_event_logs ADD COLUMN last_http_status INTEGER;

-- Rows written by the former ingest DLQ path have no event id; NULLs never conflict.
CREATE UNIQUE INDEX ux_webhook_event_logs_event_id ON webhook_event_logs(event_id);

-- Subscription lookup by tenant and event type on every ingested event
CREATE INDEX idx_subscription_tenant_status ON subscription(tenant_id, status);
