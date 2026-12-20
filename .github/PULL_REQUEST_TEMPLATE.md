## What and why

<!-- What does this change, and why? Link the issue it addresses (Fixes #123). -->

## How it was tested

<!-- Tests added or updated, manual checks. -->

## Checklist

- [ ] `./gradlew build` passes (NullAway, unit and integration tests)
- [ ] Documentation (`docs/`) updated for user-facing changes
- [ ] `CHANGELOG.md` (`Unreleased`) updated for user-facing changes
- [ ] OpenAPI description regenerated if the REST API changed (`UPDATE_OPENAPI=true ./gradlew test --tests OpenApiSpecIT`)
