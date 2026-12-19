# Hooks Foundry

<p align="center">
  Hooks Foundry is a full-featured webhooks platform.
</p>

<p align="center">
  <img src="docs/modules/ROOT/images/banner.png" alt="Hooks Foundry">
</p>

<p align="center">
  Turn the events already flowing through Kafka into signed, retried webhooks for your customers.
</p>

<p align="center">
  <a href="https://vanroy.github.io/hooks-foundry/">Documentation</a> •
  <a href="#quickstart">Quickstart</a> •
  <a href="#install">Install</a> •
  <a href="#development">Development</a> •
  <a href="#releases">Releases</a> •
  <a href="#contributing">Contributing</a>
</p>

---

## Overview

- **Kafka or AWS in**: connectors consume your Kafka topics (Amazon MSK included) or Amazon SQS queues fed by
  EventBridge, SNS, S3 or Pipes, with no Kafka needed (any JSON; CloudEvents, EventBridge and SNS envelopes understood).
- **Declarative rules**: YAML files decide which events become webhooks, the tenant that owns them,
  the event type, and the payload (JSON templates). See [the rules guide](https://vanroy.github.io/hooks-foundry/hooks-foundry/rules/index.html).
- **Subscriptions** per tenant and event type, with [Standard Webhooks](https://www.standardwebhooks.com/) signatures:
  symmetric (`whsec_`, `v1`) or asymmetric (Ed25519 `whpk_`, `v2a`).
- **Reliable delivery**: webhooks sent as events are consumed; non-blocking retries (exponential backoff, jitter,
  `Retry-After`) through SQS visibility timeouts or Kafka retry topics; delivery log, dead letters and replay, admin console.

## Quickstart

```bash
cd examples/quickstart
docker compose up -d
```

Then follow the [getting started guide](https://vanroy.github.io/hooks-foundry/hooks-foundry/getting-started.html)
to subscribe to an event type and deliver a first webhook.

## Install

The production image is a GraalVM native executable on a distroless base (`linux/amd64`, `linux/arm64`):

```bash
docker run -d -p 8080:8080 \
  -v "$PWD/config:/etc/hooks-foundry:ro" \
  ghcr.io/vanroy/hooks-foundry:latest
```

`config/application.yaml` holds the settings (PostgreSQL, Kafka connectors, delivery), `config/rules/*.yaml` the rules.
See [Docker](https://vanroy.github.io/hooks-foundry/hooks-foundry/installation/docker.html),
[Kubernetes](https://vanroy.github.io/hooks-foundry/hooks-foundry/installation/kubernetes.html) and the
[configuration reference](https://vanroy.github.io/hooks-foundry/hooks-foundry/configuration.html).

## Development

Requirements: Java 25, Docker.

```bash
./gradlew build                          # compile (NullAway), unit + integration tests (Docker Compose)
./gradlew bootRun                        # run against the services of compose.yaml (started automatically)
docker compose --profile app up --build  # the whole stack, Hooks Foundry on the JVM (Dockerfile.jvm)
docker build -t hooks-foundry .          # the production native image (several minutes, ~6 GB of memory)
npm ci && npm run docs                   # documentation site (Antora) in build/site
```

`bootRun` uses the quickstart rules (`examples/quickstart/config/rules`); set `HOOKS_FOUNDRY_RULES_LOCATIONS` to use others.

## Releases

### Changelog

No version has been released yet.

#### Unreleased
- Kafka connectors with partition-level consumer concurrency.
- Amazon SQS connectors (AWS SDK v2) with input formats `raw`, `sns`, `eventbridge` and `cloudevents`:
  no Kafka needed. Retries hide the message (visibility timeout, extended while processing); redrive policy as safety net.
- Webhooks delivered while the input message is consumed, in parallel for a fan-out; on a retry, only the
  deliveries not yet finished are attempted again. Kafka connectors retry failed deliveries through retry topics
  (exponential backoff, per-message jitter, `Retry-After`); there is no deliveries topic nor dead-letter topic anymore.
- Amazon MSK IAM authentication (`aws-msk-iam-auth`).
- Delivery log: one row per event and subscription, with attempt count, status, last HTTP status and error.
- Replay of failed or dead-lettered deliveries.
- Standard Webhooks headers (`webhook-id`, `webhook-timestamp`, `webhook-signature`) with symmetric
  (`whsec_`, `v1`) and asymmetric (Ed25519 `whsk_`/`whpk_`, `v2a`) signing keys.
- Rule files loaded from configurable locations (`hooks-foundry.rules.locations`, globs, several rules per file),
  validated at startup. Rules now require a unique `id`, from which event ids are derived.
- Template placeholders render JSON values; `<hf.event.type>` and `<hf.event>` predefined variables.
- Native Docker image (GraalVM, distroless, amd64/arm64) and Antora documentation.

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