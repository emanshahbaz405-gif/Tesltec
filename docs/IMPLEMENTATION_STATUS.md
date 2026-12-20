# Tesltec implementation status

## Ordered delivery plan

1. **Secure Android Pi runtime** — the secure process boundary and pinned CI provisioning are implemented. The first Android host/installer slice is now in `AlpineRuntimeHost.kt`: it launches the ARM64 PRoot payload from `ApplicationInfo.nativeLibraryDir` through `/system/bin/linker64`, keeps Alpine data in app-private storage, verifies SHA-256 manifests, extracts RootFS with path/link checks and promotes the new install through a staging/backup rename with interrupted-promotion recovery. It also configures guest DNS from Android/VPN network properties. `targetSdk` remains 35. Node.js >=22.19.0 bootstrap is implemented through Alpine `apk`. Physical-device instrumentation tests were added for Alpine boot and Node version. The CI script now packages PRoot as `jniLibs/arm64-v8a/libproot.so`, validates AArch64 ELF, and generates the runtime manifest. This is implementation progress only: CI has not yet passed for this revision and no physical Android device run has been completed. Pi Bridge transport/handshake/request/cancellation integration remains pending.
2. **Multi-provider AI engine** — OpenAI, Anthropic, Gemini and OpenAI-compatible non-streaming adapters implemented and connected to the Persian chat screen. Provider streaming, cancellation UI and custom endpoint configuration remain pending.
3. **Secure API-key storage** — implemented with Android Keystore AES-256-GCM and app-private encrypted preferences. Provider keys are not bundled in source.
4. **Persistent project memory** — encrypted SQLite memory store implemented with exact project scoping and authenticated encryption. Automatic memory extraction, retrieval policy and memory controls remain pending.
5. **Conversation UI/history/assistant management** — Persian chat UI, provider setup, encrypted message bodies, project-scoped conversation history, built-in assistant selection and custom assistant creation implemented. Conversation deletion and custom assistant edit/delete UI remain pending.
6. **GitHub, files, documents and MCP** — read-only GitHub connector, guarded MCP JSON-RPC client with initialization handshake/per-call approval gate, and SAF text/Markdown importer implemented. Setup screens, visible approval UI, MCP SSE, GitHub write actions and PDF/DOCX/XLSX ingestion remain pending.
7. **Specialist assistants and task management** — built-in/custom assistant profile storage and project-scoped task store with validated state transitions implemented. Task UI and task-to-tool workflows remain pending.
8. **Controlled Android automation** — narrow approval-gated broker implemented for HTTPS opening, text sharing and clipboard. Visible approval UI is not wired, so no action is enabled from the UI. Accessibility, shell, root and background automation are excluded.
9. **Security, compatibility, tests and APK release** — Android Gradle CI workflow and Gradle 8.13 wrapper added. A CI run must complete successfully before compilation, tests or APK output can be claimed as verified.

## Current release blockers

- Physical ARM64 Android 13+ validation of nativeLibraryDir PRoot execution, Alpine RootFS install, Node >=22.19.0 bootstrap and restart/interrupted-install recovery. Pi Bridge transport, ping/handshake, request and cancellation integration are still pending.
- Provider streaming and cancellation.
- GitHub/MCP/document setup screens and visible action approval UI.
- Task management UI and automatic memory extraction/controls.
- The current CI run for the host/installer revision is pending; no APK artifact has been verified and no physical-device test has passed.
