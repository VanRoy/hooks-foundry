# Hooks Foundry

<p align="center">
  Hooks Foundry is a full-featured webhooks platform.
</p>

<p align="center">
  <a href="https://github.com/vanroy/hooks-foundry/actions/workflows/image.yml"><img src="https://github.com/vanroy/hooks-foundry/actions/workflows/image.yml/badge.svg" alt="Build"></a>
  <a href="https://vanroy.github.io/hooks-foundry/"><img src="https://img.shields.io/badge/docs-antora-bc483a" alt="Documentation"></a>
  <a href="LICENSE.md"><img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT License"></a>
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
  <a href="CONTRIBUTING.md">Contributing</a>
</p>

---

## Overview

- **Kafka or AWS in**: connectors consume your Kafka topics (Amazon MSK included) or Amazon SQS queues fed by
  EventBridge, SNS, S3 or Pipes, with no Kafka needed (any JSON; CloudEvents, EventBridge and SNS envelopes understood).
- **Declarative rules**: YAML files decide which events become webhooks, the tenant that owns them,
  the event type, and the payload (JSON templates). See [the rules guide](https://vanroy.github.io/hooks-foundry/hooks-foundry/rules/index.html).
- **REST API and admin console** to manage subscriptions, browse deliveries and replay them
  ([OpenAPI](https://vanroy.github.io/hooks-foundry/hooks-foundry/api.html)).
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
It also lets webhooks reach local receivers, which production setups block (SSRF protection).

## Security

The REST API and the admin console have **no authentication** yet: keep them on a private network or behind an
authenticating proxy. Outbound webhooks only reach public addresses by default. See [SECURITY.md](SECURITY.md) and
[Security](https://vanroy.github.io/hooks-foundry/hooks-foundry/operations.html#security) to report a vulnerability or
harden a deployment.

## Releases

Images are published to `ghcr.io/vanroy/hooks-foundry` (`:latest` and `:X.Y.Z` for releases, `:edge` for `main`).
See the [changelog](CHANGELOG.md) and the [GitHub releases](https://github.com/vanroy/hooks-foundry/releases).

## Contributing

Contributions are welcome: read [CONTRIBUTING.md](CONTRIBUTING.md) and the [code of conduct](CODE_OF_CONDUCT.md).

## License

[MIT](LICENSE.md)
