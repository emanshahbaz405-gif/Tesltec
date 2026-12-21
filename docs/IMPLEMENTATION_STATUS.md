# Tesltec implementation status

**Authoritative project status — updated 2026-12-21**

This document is the source of truth for delivery state. A feature is not complete merely because source code exists: its acceptance tests must execute and pass. CI success does not replace physical-device validation.

## Non-negotiable delivery constraints

- Work on the existing `main` branch; do not create parallel branches.
- Do not create a new APK during the current engineering stages. APK packaging is deferred until the ordered implementation, automated validation and release gates below are complete.
- Do not activate or integrate Pi Bridge transport before Alpine/Node Runtime acceptance on a physical ARM64 Android 13+ device.
- A zero-test result (for example TAP `1..0`) is a failure of test coverage, not a successful test run.
- Adapt Aether selectively. Improve components for Tesltec's Android lifecycle, privacy, security, maintainability and user experience; preserve GPL-3.0 obligations and record every adopted upstream component.

## Current verified state

### 1. Secure Android Runtime — implementation present, device acceptance pending

Implemented in source:
- ARM64 ABI and SHA-256 verification for PRoot, loader, libtalloc and compressed Alpine RootFS.
- Bounded RootFS extraction with path traversal and link-target checks, staging/backup promotion and recovery.
- PRoot launch through `/system/bin/linker64` from `ApplicationInfo.nativeLibraryDir`, retaining targetSdk 35.
- Android/VPN DNS discovery, guest mounts and per-project workspace.
- Node.js bootstrap/check with minimum version 22.19.0.

Not accepted yet:
- Physical ARM64 Android 13+ execution of PRoot and Alpine commands.
- Node.js >=22.19.0 installation/version verification on that device.
- Restart reuse and interrupted-install recovery on device.

**Gate:** do not enable Pi Bridge transport until all Runtime checks above pass on the target device and the results are recorded.

### 2. Multi-provider engine — IN PROGRESS; CI currently red

Implemented in source:
- OpenAI, Anthropic, Gemini and OpenAI-compatible adapters.
- SSE parsing, provider-specific delta extraction, HTTPS endpoint/model validation and bounded response handling.
- Provider-specific UI status, cancellation action, draft restoration and transient marking of incomplete assistant output.
- Manual retry only; no automatic retry and no duplicate prompt append on retry.

Automated coverage currently includes provider-specific streaming, error-event/non-SSE rejection, read timeout, mid-body disconnect and cancellation.

**Current CI fact:** main commit `128a8df2550de2513a30f26e524ea9ee969e6b41` (run 71) failed in `cancellingRequestCancelsUnderlyingHttpCallPromptly`. The disconnect test no longer appears in the failing-test list. The Cancellation failure is not accepted as solved; inspect and correct the implementation/test based on the exact failure, then rerun the aggregate workflow.

Remaining acceptance:
1. Cancellation promptly closes the active OkHttp call and completes as coroutine cancellation, without leaking an IOException as an unhandled child failure.
2. Tests independently verify all four providers' streaming and request formats.
3. Endpoint/model validation has positive and negative test coverage.
4. Timeout, disconnect, provider error, malformed JSON and non-SSE responses fail safely.
5. Partial text is never persisted as a completed assistant answer; retry does not duplicate the user prompt.
6. Provider status remains correct when switching providers and after success, cancellation and failure.
7. Aggregate CI completes with conclusion `success`.

### 3. Pi Bridge — intentionally blocked

- Tesltec-owned JSONL protocol parsing exists in core and has unit tests.
- CI downloads a pinned Aether Pi Bridge source set and builds bridge assets.
- The current provisioning script did not download the upstream `pi-bridge/tests/bridge.test.mjs` file even though the upstream package test script references `tests/*.test.mjs`. Consequently, CI printed TAP `1..0` with zero tests. This is a false-green test invocation and must be fixed before treating upstream bridge tests as run.
- Building a bridge bundle in CI is not the same as installing or activating Pi Bridge in the app.

**Gate:** fix test discovery by downloading and hash-verifying the exact pinned upstream test file(s), enforce a non-zero test count, and pass tests. Still do not implement transport/handshake/request integration until Runtime device acceptance passes.

### 4. Secure API-key storage — foundation implemented

Android Keystore AES-256-GCM encrypted storage exists, with bounded identifiers/values and fail-closed behavior. Remaining work: complete credential management UI (mask, confirm, update, delete), usability/error states and security tests for corruption/key invalidation and provider isolation.

### 5. Persistent project memory — storage foundation implemented

Encrypted SQLite records, authenticated project scoping and bounded reads exist. Remaining: consent-aware extraction, summarization, retrieval policy, prompt integration, edit/delete/forget controls, retention and privacy UX. Memory must never cross project boundaries implicitly.

### 6. Conversation history and assistant management — foundation implemented

Encrypted message bodies, project-scoped conversation persistence and built-in/custom assistant profile storage exist. Remaining: complete assistant edit/delete UI, conversation deletion/export, schema migration strategy and integration with project memory.

### 7. GitHub, documents and MCP — foundations implemented

Read-only GitHub access, guarded MCP JSON-RPC initialization/tool calls and SAF TXT/Markdown import exist. Remaining: connector setup screens, secure token management, visible per-action approval UI, MCP streaming/session lifecycle, explicitly approved GitHub write operations and PDF/DOCX/XLSX/OCR ingestion.

### 8. Specialist assistants and task management — storage foundation implemented

Assistant profiles and project-scoped task state transitions exist. Remaining: task UI, progress/status reporting, tool orchestration and approval-gated task execution.

### 9. Controlled Android actions — broker foundation implemented

The broker allowlists HTTPS opening, bounded text sharing and clipboard actions behind an injected approval gate. The visible approval UI is not connected; actions must remain unavailable from user-facing flows until explicit confirmation, denial, audit logging and per-action tests are implemented. Accessibility, shell, root and background automation remain out of scope.

## Ordered remaining roadmap

1. Correct the documentation and zero-test Pi Bridge test-discovery defect; keep Pi Bridge inactive.
2. Diagnose and fix the real Cancellation failure without weakening the assertion; complete provider/streaming test coverage.
3. Make the aggregate unit-test CI green. Do not package APKs.
4. Complete credential UI/security tests and project-memory extraction/retrieval/privacy controls.
5. Complete conversation lifecycle/migrations and assistant management UI.
6. Complete GitHub/MCP/document setup, approval UX and supported document ingestion.
7. Complete task management UI and permission-aware tool execution.
8. Complete controlled Android action approval, denial and audit UX.
9. Only after the preceding work is accepted, return to physical-device Runtime validation. This includes PRoot, Alpine, Node, restart/recovery and recorded device logs.
10. Only after Runtime acceptance, begin Pi Bridge transport integration and on-device ping/handshake, harmless request/response, cancellation and lifecycle tests.
11. After all product, security, CI and device gates pass, produce one release-candidate APK and perform final installation/regression checks.

## CI and release policy

The current workflow runs unit tests and provisions pinned runtime/bridge assets. APK assembly and artifact publication are intentionally absent. Record the exact main commit, workflow run URL, conclusion, executed test count and failed tests for every acceptance decision. Never infer success from compilation alone, a skipped step, a cancelled run or a test runner reporting zero tests.
