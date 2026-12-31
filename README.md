# Tesltec

**The Eye of Sorrow Intelligence** — a Persian-first, Android-only personal AI assistant.

Tesltec is an independent Android project that selectively adapts upstream Aether components where useful. Adopted components are reviewed and isolated behind Tesltec-owned contracts, with Android lifecycle, privacy, security and maintainability requirements. The project preserves the applicable GPL-3.0 obligations and attribution.

## Current implementation snapshot

- Android application built with Kotlin and Jetpack Compose; minSdk 26 and targetSdk 35.
- Persian-first chat interface with built-in and custom assistant profiles.
- OpenAI, Anthropic, Gemini and OpenAI-compatible provider adapters, SSE streaming and cancellation.
- HTTPS endpoint/model validation and Android Keystore AES-256-GCM encrypted API-key storage.
- Encrypted project-scoped memory with manual notes, edit/delete, priority/expiry metadata, workspace consent and bounded context injection into chat. CI validates v1→v3 migration, encrypted-record preservation, project isolation, authenticated project binding and expiry cleanup. Semantic relevance ranking and a full project registry remain planned.
- Opt-in multi-assistant coordinator connected to actual provider calls, with ordered specialist steps and synthesis.
- Encrypted assistant execution history with project/conversation/task/assistant identifiers and a history UI.
- Tool Registry with project-bound execution, deny-by-default approval for write tools, a user approval gate and append-only audit history.
- Currently registered tools: read-only GitHub current-user/repository lookup and project-memory list/save. Memory save requires explicit approval.
- Read-only GitHub connector, guarded MCP JSON-RPC client and SAF TXT/Markdown import foundations. MCP and document ingestion adapters are not yet fully connected to the Tool Registry.
- ARM64 PRoot/Alpine runtime provisioning, integrity checks and Node.js bootstrap (minimum 22.19.0) are implemented. Physical-device execution and recovery remain unverified.
- Pi Bridge protocol parsing and pinned source preparation exist. Operational transport and chat integration remain blocked until Runtime is accepted on a real ARM64 Android device.

This is an in-progress engineering project, not a release-ready APK. The authoritative status, evidence and ordered completion plan are in [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md).

## Current validation

**Current main:** \`5baa047394e4d51e5ba78c9f4e9fd457823b8519\`  
**Baseline audit commit:** \`4297ae533a88ffcf5b6289533c751769bf1db2a2\`  
**Phase 1 implementation:** source-date extraction and deterministic aggregation are implemented on main; final CI acceptance is still pending.

Current validation runs:
- [Android validation 53029375085](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/53029375085): pending.
- [Android private-storage smoke 53029375110](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/53029375110): pending.
- [Qwen evidence acceptance 53028819326](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/53028819326): pending. This run covers the latest source-date/Qwen changes; the Android validation run covers the latest MainActivity and project-context integration.

Earlier stage-1 runs exposed two implementation issues (test declaration escaping and an unsupported evidence-envelope kind). Both were corrected in subsequent main commits; the latest runs above are the acceptance authority.

The project has not produced a release APK or installed an APK on the user's phone. The baseline, dependency map, SQLite inventory and exact migration plan are documented in [the 2026-12-31 audit](docs/BASELINE_AND_DEPENDENCY_AUDIT_2026-12-31.md).

## Modules

- `app`: Android application, Compose UI, local persistence, credentials, document import, runtime host and automation boundary.
- `core`: agent/model contracts, HTTP model adapters, Pi JSONL protocol and connector clients.
- `tools`: permission-aware tool contracts, registry and tool adapters.
- `docs`: architecture, security, extraction register and implementation status.

## Build prerequisites

- Android Studio with JDK 17
- Android SDK 36
- Gradle Wrapper (Gradle 8.13)

For local development only:

```bash
./gradlew :app:assembleDebug
```

APK assembly is deliberately excluded from routine CI. Do not create an APK without a defined test scenario or release gate.

## Aether attribution and licensing

Tesltec selectively adapts components and prepares pinned runtime assets from [Aether](https://github.com/Zhou-Shilin/Aether), pinned in the build script to commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9`. The project is GPL-3.0. Preserve LICENSE, THIRD_PARTY_NOTICES.md and the extraction register; comply with applicable source and notice obligations when distributing covered derivative components.

## Product boundaries and next milestones

- Android is the only client in scope until its release criteria are met.
- First priority: stabilize CI and validate encrypted history/audit persistence.
- Next: complete memory quality, tool registry integrations, assistant orchestration and the Android UX.
- Then: perform physical-device Runtime acceptance; only after that enable Pi Bridge transport.
- Build a test APK only when real-device evidence is needed. Build the release APK after all product, security, CI and device gates pass.
