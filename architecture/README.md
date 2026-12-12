# Architecture Guard

`allowed-dependencies.json` is the single source of truth for product-module edges.

Rules enforced in the final gate:

1. The resolved production project dependency graph must be a subset of
   `allowedProjectDependencies` for every product module.
2. Tooling modules (`:macrobenchmark`, `:baselineprofile`) have separate test/tooling
   dependencies and must not be referenced from product modules.
3. Any new product module must be registered here; unknown modules are rejected.
4. Legacy `:lib-*` modules must disappear before the final verification.
5. Konsist rules check source-level imports that Gradle cannot see
   (for example `android.*` in pure modules and feature → feature imports).

The checker itself is implemented during P1/P11; this file is intentionally
declarative so Groovy/Kotlin DSL changes cannot bypass it by using `api` or a
flavor-specific configuration.
