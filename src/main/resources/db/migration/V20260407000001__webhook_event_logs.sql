CREATE TABLE webhook_event_logs (
    id UUID PRIMARY KEY,
    subscription_id UUID NOT NULL,
    event_id UUID NOT NULL,
    destination VARCHAR(2048) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 1,
    last_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    error_message TEXT,
    payload TEXT NOT NULL,
    signature VARCHAR(1024) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_webhook_event_logs_subscription_id ON webhook_event_logs(subscription_id);
CREATE INDEX idx_webhook_event_logs_status ON webhook_event_logs(status);
CREATE INDEX idx_webhook_event_logs_created_at ON webhook_event_logs(created_at);
CREATE INDEX idx_webhook_event_logs_subscription_status ON webhook_event_logs(subscription_id, status);

COMMENT ON TABLE webhook_event_logs IS 'Tracks webhook delivery attempts for retry and audit purposes';
-- FOREIGN KEY constraints managed by application logic if needed
