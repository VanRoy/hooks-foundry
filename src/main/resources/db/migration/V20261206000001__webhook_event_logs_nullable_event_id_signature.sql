-- The Kafka container error-handler (DLQ) path records a failed event log from the
-- raw ConsumerRecord, which carries neither the original event id nor a webhook
-- signature, and may carry no value at all (tombstone). These columns are therefore
-- optional for retry/DLQ rows.
ALTER TABLE webhook_event_logs ALTER COLUMN event_id DROP NOT NULL;
ALTER TABLE webhook_event_logs ALTER COLUMN signature DROP NOT NULL;
ALTER TABLE webhook_event_logs ALTER COLUMN payload DROP NOT NULL;
