# Security Policy

## Supported versions

Hooks Foundry has not reached 1.0. Security fixes are made on `main` and released in the next version; only the
latest release is supported.

## Reporting a vulnerability

**Do not open a public issue.** Report it privately through
[GitHub private vulnerability reporting](https://github.com/vanroy/hooks-foundry/security/advisories/new).

Include the affected version, the configuration involved, and steps to reproduce. You will get an answer within
7 days. Once a fix is released, the advisory is published with credit to the reporter, unless you prefer otherwise.

## Deployment model

Know these points before you deploy:

- **The REST API and the admin console have no authentication.** Anyone who reaches port 8080 can manage every
  tenant's subscriptions and read delivery payloads. Keep the port on a private network, or put an authenticating
  proxy in front of it. See [Security](https://vanroy.github.io/hooks-foundry/hooks-foundry/operations.html#security).
- **Outbound requests**: by default, webhooks only reach public addresses (SSRF protection). Opening private networks
  (`hooks-foundry.delivery.http.destinations.allow-private-networks`) lets API clients make Hooks Foundry call
  internal services.
- **Signing keys** are stored in PostgreSQL. Restrict access to the database and its backups.
