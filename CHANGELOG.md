# Changelog

All notable changes to Hooks Foundry are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/).
Before 1.0, minor versions may contain breaking changes; they are called out below.

## [Unreleased]

### Added
- Kafka connectors with partition-level consumer concurrency.
- Amazon SQS connectors (AWS SDK v2) with input formats `raw`, `sns`, `eventbridge` and `cloudevents`:
  no Kafka needed. The visibility is extended while a message is processed; redrive policy as safety net.
- Webhooks delivered while the input message is consumed, in parallel for a fan-out. Failed deliveries are kept in
  the PostgreSQL delivery log and retried by a dispatcher on every instance (`FOR UPDATE SKIP LOCKED`), with
  exponential backoff, per-delivery jitter and `Retry-After` (`hooks-foundry.delivery.dispatcher.*`): no retry
  topic, no permission to send to the input queues. The payload of a fan-out is stored once.
- Amazon MSK IAM authentication (`aws-msk-iam-auth`).
- Delivery log: one row per event and subscription, with attempt count, status, last HTTP status and error.
- Replay of failed or dead-lettered deliveries, whatever their connector.
- Standard Webhooks headers (`webhook-id`, `webhook-timestamp`, `webhook-signature`) with symmetric
  (`whsec_`, `v1`) and asymmetric (Ed25519 `whsk_`/`whpk_`, `v2a`) signing keys.
- Rule files loaded from configurable locations (`hooks-foundry.rules.locations`, globs, several rules per file),
  validated at startup. Rules require a unique `id`, from which event ids are derived.
- Template placeholders render JSON values; `<hf.event.type>` and `<hf.event>` predefined variables.
- Admin console (`/ui`): subscriptions, deliveries, replay, key rotation.
- REST API for the whole subscription lifecycle: list, read, update, delete, enable/pause/disable, key rotation and
  test webhooks (`/tenants/{tenantId}/subscriptions/...`). Paginated, tenant-scoped delivery log, delivery detail
  with payload, and replay (`.../subscriptions/{id}/deliveries/...`).
- OpenAPI 3.1 description of the API, published with the documentation.
- SSRF protection: subscription URLs must resolve to public addresses, checked on save and before every attempt
  (`hooks-foundry.delivery.http.destinations.*`).
- Native Docker image (GraalVM, distroless, amd64/arm64) and Antora documentation.

### Changed
- The delivery log API moved from `/api/webhook-events/...` to
  `/tenants/{tenantId}/subscriptions/{subscriptionId}/deliveries/...`.
- Subscription creation requires a `name`.

[Unreleased]: https://github.com/vanroy/hooks-foundry/commits/main
