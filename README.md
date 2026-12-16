# Hooks Foundry

<p align="center">
  Hooks Foundry is a full-featured webhooks platform.
</p>

<p align="center">
  <a href="#overview">Overview</a> •
  <a href="#install">Install</a> •
  <a href="#quickstart">Quickstart</a> •
  <a href="#setup">Setup</a> •
  <a href="#usage">Usage</a> •
  <a href="#releases">Releases</a> •
  <a href="#contributing">Contributing</a>
</p>

---

# Overview

## Install

### npm
```bash
npm install hooks-foundry
```

### Docker
```bash
docker pull vanroy/hooks-foundry:latest
```

### Kubernetes
```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: hooks-foundry
spec:
  replicas: 3
  template:
    spec:
      containers:
      - name: hooks-foundry
        image: vanroy/hooks-foundry:latest
```

## Quickstart

### Create webhook example project
```bash
mkdir my-webhook-project && cd my-webhook-project
```

### Sample payload
```json
{
  "event": "order.created",
  "data": { "orderId": "123" }
}
```

### Testing instructions
1. Start the application
2. Send a test event via `curl`
3. Verify delivery in webhook logs

## Setup

### Configure environment variables
```env
HOOKS_PORT=8080
HOOKS_DATABASE_URL=jdbc:postgresql://localhost:5432/hooks
```

### Initialize configuration files
```bash
./hooks-foundry init
```

## Usage

### Webhook creation workflow
1. Define webhook endpoint
2. Set event triggers
3. Configure retry policy

### Event handling patterns
- Partition-level parallelism: each Kafka connector runs `concurrency` consumers.
- One delivery per event and subscription, published to an internal `hooks-foundry.deliveries` topic.
- Non-blocking delivery retries on Kafka retry topics: exponential backoff (10s doubling up to 1h by default)
  with per-message jitter, honoring `Retry-After`. A failing endpoint never delays other subscriptions.
  Delivery order per subscription is not guaranteed once a delivery is retried.
- Permanent failures (most 4xx, redirects) and exhausted retries go to the `hooks-foundry.deliveries-dlt`
  dead-letter topic; dead-lettered deliveries can be replayed through the API.
- Input that cannot be processed (not JSON, rule evaluation error) goes to `hooks-foundry.ingest-dlq`.
- Standard Webhooks signatures: symmetric (`whsec_` secret, `v1`) or asymmetric (Ed25519 `whpk_` public key, `v2a`).

## Releases

### Changelog

No version has been released yet.

#### Unreleased
- Kafka connectors with partition-level consumer concurrency.
- Webhook delivery through an internal deliveries topic, with non-blocking retry topics
  (exponential backoff, per-message jitter, `Retry-After`) and a dead-letter topic.
- Delivery log: one row per event and subscription, with attempt count, status, last HTTP status and error.
- Replay of failed or dead-lettered deliveries.
- Standard Webhooks headers (`webhook-id`, `webhook-timestamp`, `webhook-signature`) with symmetric
  (`whsec_`, `v1`) and asymmetric (Ed25519 `whsk_`/`whpk_`, `v2a`) signing keys.

### GitHub releases
[View releases on GitHub](https://github.com/vanroy/hooks-foundry/releases)

## Contributing

### Code contribution guidelines
1. Fork the repository
2. Create your feature branch
3. Commit your changes
4. Push to the branch
5. Open a pull request

### Pull request template
```markdown
## Description

<!-- Describe your changes -->

## Checklist
- [ ] Code compiles
- [ ] Tests pass
- [ ] Documentation updated
```

### Issue reporting process
1. Search existing issues
2. Create a new issue with reproduction steps
3. Include environment details

### Community standards
- Be respectful
- Provide clear documentation
- Follow coding conventions