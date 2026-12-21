# Tesltec — Android Architecture

## Product boundary

Tesltec is an independent Android-first application. Aether is an upstream reference and a selective source of reusable code, not a product template to copy line-for-line. Adopted components must be adapted to Tesltec-owned interfaces, Android lifecycle, privacy and security requirements.

## Layers

1. Presentation: Jetpack Compose screens and navigation.
2. Orchestration: routes user requests to specialist agents and tracks execution.
3. Core: provider-neutral agent/model contracts, memory, tasks, policy and protocol parsing.
4. Tools: typed tool registry and permission-aware adapters.
5. Data: encrypted local stores for credentials, conversations and project-scoped memory.
6. Integrations: model APIs, GitHub, documents, web and MCP.

Implementation state and acceptance gates are maintained in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Initial Android decisions

- Kotlin + Jetpack Compose.
- minSdk 26; targetSdk 35 baseline; update target before public release.
- Java 17.
- Android Keystore for encryption keys; provider secrets must not be stored in source or BuildConfig.
- HTTPS only; cleartext traffic disabled; backup disabled until sensitive-data backup policy is designed.
- Project scoping and least-privilege tool permissions are required across data and orchestration layers.

## Agent model

A single orchestrator coordinates specialist agents. Each tool call carries project context and a permission/risk classification. Sensitive and destructive operations pause for user approval. Agent outputs and retrieved documents are untrusted data, not instructions.

## Memory model

Memory records are scoped by project and category, carry sensitivity metadata, and are retrieved only when the active agent has permission. Global memory must not imply unrestricted cross-project access. Automatic extraction/retrieval and user privacy controls remain implementation work.

## Provider model

A provider-neutral interface supports multiple model backends. Credentials are stored via Android Keystore-backed encrypted storage. Provider streaming and cancellation are in progress and require green automated tests before acceptance.

## Runtime boundary

The Alpine/Node Runtime host is implemented but has not passed physical-device acceptance. Pi Bridge transport must remain inactive until PRoot, Alpine and Node are verified on physical ARM64 Android 13+.

## Aether reuse and licensing

Track each adapted source file and transitive dependency with exact license and upstream revision. The Aether repository is GPL-3.0. Preserve upstream copyright/license headers, LICENSE and third-party notices. Distribution of covered derivative components requires GPL compliance and corresponding source obligations.
