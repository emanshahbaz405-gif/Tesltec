# Tesltec — Initial Android Architecture

## Product boundary
Tesltec is a new Android-first application. Aether is an upstream reference and a selective source of reusable code. This project is not a rename or fork of Aether.

## Layers
1. Presentation: Jetpack Compose screens and navigation.
2. Orchestration: routes user requests to specialist agents and tracks execution.
3. Core: provider-neutral agent contracts, model abstraction, memory, tasks and approval policy.
4. Tools: typed tool registry and permission-aware adapters.
5. Data: Room repositories, encrypted credential references and project-scoped memory (to be implemented).
6. Integrations: model APIs, GitHub, documents, web and MCP (to be implemented).

## Initial Android decisions
- Kotlin + Jetpack Compose.
- minSdk 26; targetSdk 35 baseline; update target before public release.
- Java 17.
- Room for persistent data; DataStore for preferences.
- Android Keystore for encryption keys; do not store provider secrets in source or BuildConfig.
- HTTPS only; cleartext traffic disabled; backup disabled until sensitive-data backup policy is designed.
- Accessibility automation is not enabled in the initial scaffold. Add only after explicit user consent, clear disclosures and a constrained action policy.

## Agent model
A single orchestrator coordinates specialist agents. Each tool call carries a project context and a permission/risk classification. Sensitive and destructive operations pause for user approval. Agent outputs are not treated as trusted instructions.

## Memory model
Memory records are scoped by project and category, carry sensitivity metadata, and are retrieved only when the active agent has permission. Global memory must not imply unrestricted cross-project access.

## Provider model
A provider-neutral interface allows multiple model backends. Credentials are stored via Android Keystore-backed encrypted storage. For a future multi-user service, move provider credentials behind a backend gateway rather than embedding shared keys in APKs.

## Aether reuse policy
Reuse is allowed selectively where technically appropriate, but each source file and transitive dependency must be tracked with its exact license and upstream revision. The Aether repository is GPL-3.0. Private experimentation is distinct from distributing a derivative APK; distribution requires GPL compliance for covered derivative components. Keep notices and corresponding source where required. Do not remove upstream copyright or license headers.

## Deferred
- Node/Alpine/Termux runtime until a concrete need is proven.
- Broad Accessibility automation.
- iOS, Windows, macOS and Web clients until Android is complete.
- Public accounts, subscriptions and commercial billing.
