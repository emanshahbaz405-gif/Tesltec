# Tesltec

**The Eye of Sorrow Intelligence** — a Persian-first, Android-only personal AI assistant.

Tesltec is an independent Android project that selectively adapts upstream Aether components where useful. The goal is not line-for-line copying: adopted components must be reviewed, isolated behind Tesltec-owned contracts, hardened for Android and improved for Tesltec's product, privacy and reliability requirements.

## Current implementation snapshot

- Android: Kotlin, Jetpack Compose, minSdk 26, targetSdk 35.
- Persian-first chat UI with built-in and custom assistant profiles.
- OpenAI, Anthropic, Gemini and OpenAI-compatible HTTP adapters with SSE streaming and cancellation work.
- HTTPS endpoint/model validation, bounded responses and Android Keystore AES-256-GCM encrypted API-key storage.
- Encrypted project-scoped memory and conversation message bodies; automatic memory extraction/retrieval is not yet connected.
- Project-scoped task storage and validated state transitions; task-management UI remains pending.
- Read-only GitHub connector, guarded MCP JSON-RPC client and SAF TXT/Markdown importer foundations.
- Narrow approval-gated Android action broker; visible approval UI is not connected.
- ARM64 PRoot/Alpine runtime provisioning and host implementation exist. Physical-device execution of Alpine and Node.js remains unverified.
- Pi Bridge protocol parsing exists in core. CI builds the pinned upstream bridge bundle and its upstream test suite passes; operational Pi Bridge transport is intentionally not enabled.

This is an in-progress engineering project, not a release-ready APK. See [the authoritative implementation status](docs/IMPLEMENTATION_STATUS.md).

## Modules

- `app`: Android application, Compose UI, local persistence, credentials, document import, runtime host and automation boundary.
- `core`: agent/model contracts, HTTP model adapters, Pi JSONL protocol and connector clients.
- `tools`: permission-aware tool contracts.
- `docs`: architecture, security, extraction register and delivery status.

## Build prerequisites

- Android Studio with JDK 17
- Android SDK 36
- Gradle Wrapper (Gradle 8.13)

For local development only:

```bash
./gradlew :app:assembleDebug
```

APK assembly is deliberately excluded from the current CI validation workflow. Do not produce or distribute a new APK until the release gates in the implementation status are explicitly met.

## Aether attribution and licensing

Tesltec selectively adapts components and builds pinned runtime assets from [Aether](https://github.com/Zhou-Shilin/Aether), pinned in the build script to commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9`. The project is GPL-3.0. Preserve LICENSE, THIRD_PARTY_NOTICES.md and the extraction register; comply with applicable source and notice obligations when distributing covered derivative components.

## Important boundaries

- Physical ARM64 Android 13+ validation of PRoot, Alpine and Node.js is still a release gate.
- Pi Bridge transport/handshake/request/cancellation integration is blocked until Runtime acceptance is complete.
- The latest recorded aggregate Android validation (run 95) completed successfully on commit `1f38ce0fb72642dd134d20465b031977b027988e`; subsequent responsive UI edits still require validation. See the implementation status for current release gates.
- GitHub/MCP setup screens, visible action approvals, richer document ingestion, task UI and automatic memory controls remain planned work.
- Android is the only client in scope until its release criteria are met.
