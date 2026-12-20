-- Webhook subscriptions of the tenants
create table subscription (
    id          uuid primary key,
    tenant_id   varchar(255),
    name        varchar(255),
    url         varchar(2048) not null,
    status      varchar(16)   not null default 'enabled' check (status in ('enabled', 'disabled', 'paused')),
    event_types text[]        not null,
    -- Signing keys, Standard Webhooks serialization:
    --   symmetric  {"secret": "whsec_<base64>", "public_key": null, "expiration": ...}
    --   asymmetric {"secret": "whsk_<base64 seed>", "public_key": "whpk_<base64>", "expiration": ...}
    signatures  jsonb         not null,
    created_at  timestamptz   not null default now(),
    updated_at  timestamptz   not null default now()
);

-- Subscription lookup by tenant and event type on every ingested event
create index ix_subscription_tenant_status on subscription (tenant_id, status);

-- An input message matched by one rule: the transformed payload, stored once whatever the fan-out
create table event (
    id         uuid primary key, -- derived from the input message and the rule: stable on re-processing
    type       varchar(255) not null,
    connector  varchar(255),     -- input connector it was read from; null for test webhooks
    payload    text         not null,
    created_at timestamptz  not null default now()
);

create index ix_event_created_at on event (created_at);

-- An event sent to one subscription: the delivery log, and the queue of deliveries awaiting an attempt
create table delivery (
    id               uuid primary key,
    webhook_id       uuid          not null unique, -- webhook-id header, stable across attempts and re-processing
    event_id         uuid          not null references event (id) on delete cascade,
    subscription_id  uuid          not null,        -- no foreign key: the log outlives deleted subscriptions
    destination      varchar(2048) not null,
    status           varchar(16)   not null
        check (status in ('PENDING', 'SUCCESS', 'RETRYING', 'FAILED', 'DEAD_LETTER', 'DISCARDED')),
    attempt_count    integer       not null default 0, -- every attempt, replays included
    cycle_attempt    integer       not null default 0, -- attempts since created or replayed, against max-attempts
    next_attempt_at  timestamptz,                      -- PENDING/RETRYING: due time, or end of the lease while attempted
    last_attempt_at  timestamptz,
    last_http_status integer,
    error_message    text,
    signature        varchar(1024),
    created_at       timestamptz   not null default now()
);

create index ix_delivery_event on delivery (event_id);
create index ix_delivery_subscription_created on delivery (subscription_id, created_at desc);
create index ix_delivery_created_at on delivery (created_at);
create index ix_delivery_status on delivery (status);
-- Due deliveries, polled by the dispatchers: only the rows awaiting an attempt are indexed
create index ix_delivery_due on delivery (next_attempt_at) where status in ('PENDING', 'RETRYING');
