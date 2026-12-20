# Contributing to Hooks Foundry

Thanks for your interest in Hooks Foundry! Bug reports, documentation fixes and pull requests are welcome.

## Before you start

- **Bugs**: search the [existing issues](https://github.com/vanroy/hooks-foundry/issues) first, then open one with the
  bug report template, including the version, your configuration (without secrets) and the logs.
- **Features**: open an issue to discuss the idea before writing code, especially for new connectors or API changes.
- **Security issues**: never in a public issue. See [SECURITY.md](SECURITY.md).

## Development setup

Requirements: Java 25 (see `.tool-versions`) and Docker. Node.js 22 is only needed for the documentation.

```bash
./gradlew build                          # compile (NullAway), unit + integration tests
./gradlew bootRun                        # run against the services of compose.yaml (started automatically)
docker compose --profile app up --build  # the whole stack, Hooks Foundry on the JVM
npm ci && npm run docs                   # documentation site (Antora) in build/site
```

Integration tests (`*IT`) start PostgreSQL, Kafka, WireMock and the AWS emulator with Docker Compose (`compose.yaml`).
They live in `src/test/java/.../it`, one package per area (`api`, `ui`, `kafka`, `aws`, `azure`). Shared helpers
(REST client, WireMock, subscriptions, delivery log) are in `it.support.IntegrationTestSupport`. Tests that can share
the default application context (Kafka connectors) extend `AbstractIntegrationTest`; the other connector tests declare
their own context. The coverage report of unit and integration tests together is in
`build/reports/jacoco/test/html/index.html`.

The database schema is a single Flyway migration (`V1__init.sql`) until the first release. If your local database
was created by an earlier version of the branch, recreate it: `docker compose down -v postgres` (or drop its
`public` schema).

## Code guidelines

- **Architecture**: hexagonal. `domain` holds models, use cases and ports, with no framework code except Spring
  stereotypes. `adapters` implement the ports (PostgreSQL, HTTP sender, rules). `endpoints` are the entry points
  (REST API, admin console, the delivery dispatcher, and the input connectors in `endpoints.messaging`, one package per
  platform: `kafka`, `aws`, `azure`).
- **Null safety**: packages are `@NullMarked` (JSpecify) and NullAway fails the build. Annotate what can be null with
  `@Nullable`.
- **Tests**: every change comes with tests. Unit tests for the domain and adapters, an `*IT` for anything that crosses
  the application (API, connectors, delivery).
- **Database**: Flyway migrations in `src/main/resources/db/migration`, named `V<yyyyMMdd>NNNNNN__description.sql`.
  Never edit a migration once it is on `main`.
- **REST API**: snake_case JSON, problem details for errors, routes scoped to `/tenants/{tenantId}`. After an API
  change, regenerate the published OpenAPI description:
  `UPDATE_OPENAPI=true ./gradlew test --tests OpenApiSpecIT`, and commit `docs/modules/ROOT/attachments/openapi.yaml`.
- **Documentation**: user-facing changes update `docs/` (AsciiDoc) and the `Unreleased` section of
  [CHANGELOG.md](CHANGELOG.md). Rule examples live in `examples/` and are validated by `DocumentedRulesTest`.
- **Native image**: the production image is a GraalVM native executable. Types serialized by reflection outside of
  Spring MVC need hints in `NativeHints`.

## Pull requests

1. Fork the repository and create a branch from `main`.
2. Keep pull requests focused: one change per pull request.
3. Make sure `./gradlew build` passes.
4. Fill in the pull request template.

Commit messages: an imperative summary line (`Add SQS FIFO support`), then the why in the body if it isn't obvious.

By contributing, you agree that your contributions are licensed under the [MIT License](LICENSE.md).
