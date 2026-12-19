-- Name of the input connector a delivery came from: replays go back through its transport
-- (the connector's SQS queue, or the Kafka retry topics). NULL on rows written before.
ALTER TABLE webhook_event_logs ADD COLUMN connector VARCHAR(255);
