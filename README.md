# Tesltec

**The Eye of Sorrow Intelligence** — Persian-first Android personal AI assistant.

Tesltec is an independent Android project. The current implementation is an early development build foundation; it is not yet a release-ready APK.

## Current scope

- Android only: Kotlin, Jetpack Compose, minSdk 26, targetSdk 35.
- Persian-first chat interface and built-in/custom assistant profiles.
- Non-streaming model adapters for OpenAI, Anthropic, Gemini and OpenAI-compatible endpoints.
- API keys encrypted at rest using Android Keystore AES-256-GCM.
- Project-scoped encrypted memory and encrypted conversation message bodies.
- Project-scoped task store and state transitions.
- Read-only GitHub connector, guarded JSON-RPC MCP client and SAF text/Markdown importer foundations.
- Narrow approval-gated Android actions; no Accessibility, root or shell automation enabled.
- Early secure Pi process boundary; verified Android-compatible runtime installer and Pi runtime payload are still pending.

## Modules

- `app`: Android application, UI, local persistence, credentials, document import and automation boundary.
- `core`: agent/model contracts, HTTP model adapters, Pi JSONL protocol and connector clients.
- `tools`: permission-aware tool contracts.
- `docs`: architecture, security and implementation status.

## Build prerequisites

- Android Studio with JDK 17
- Android SDK 36
- Gradle Wrapper included (Gradle 8.13)

From the repository root:

```bash
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat :app:assembleDebug`.

**Build and tests have not yet been run.** Compilation, device compatibility and APK output remain unverified. See [implementation status](docs/IMPLEMENTATION_STATUS.md) for blockers and remaining work.

## Aether attribution and licensing

Tesltec adapts the standalone Pi JSONL protocol from [Aether](https://github.com/Zhou-Shilin/Aether). The root license is GPL-3.0. Preserve LICENSE, THIRD_PARTY_NOTICES.md and the extraction register when redistributing. See [Aether extraction register](docs/AETHER_EXTRACTION_REGISTER.md).

## Important limitations

- The Pi process boundary currently fails closed because no verified Node/Alpine runtime payload has been installed.
- Provider requests are non-streaming; model provider settings and API keys must be configured on-device.
- GitHub and MCP connectors are not yet surfaced through complete setup screens.
- MCP currently accepts JSON responses only; tool calls require an injected approval gate.
- Conversation titles and routing metadata are local plaintext; message bodies and memory payloads are encrypted.
- Automated memory extraction, task UI, visible phone-action approval dialogs, security tests and APK release are still pending.
