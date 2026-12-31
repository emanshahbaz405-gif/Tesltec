# Phase 2 — Local model provisioning and offline readiness

**Scope:** complete the software-side provisioning and recovery path for the pinned Qwen3 local model. Physical-device acceptance remains a separate gate.
**Architecture reference:** implementation order item 2 in [TESLTEC_INDEPENDENT_INTELLIGENCE_ARCHITECTURE.md](TESLTEC_INDEPENDENT_INTELLIGENCE_ARCHITECTURE.md).
**Target device:** POCO M4 Pro, Android 13, ARM64.
**Model:** Qwen3-0.6B-Q4_0.gguf, pinned SHA-256 `da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4`.

## Existing provisioning contract audited

- Fresh installations select the local provider by default; cloud providers remain opt-in.
- The model is downloaded to a temporary `.part` file.
- The downloader enforces the configured size range and pinned SHA-256 before publishing the model.
- Cancellation and download failures remove the partial file.
- The model is stored in app-private storage and the local provider has no credential or network dependency during inference.
- The native runtime is pinned and compiled for ARM64 and the emulator target in CI.

## Phase 2 implementation

The model replacement path now preserves an already verified model until the replacement payload has passed hash and size checks. Publication uses a same-directory temporary previous-file name. If the process stops between moving the previous model aside and publishing the replacement, the next repository check validates and restores the verified previous model. An invalid previous file is never treated as installed.

New unit coverage:
- failed replacement with a mismatched hash leaves the previously verified model intact;
- interrupted replacement restores the verified previous model;
- existing success, hash mismatch, size validation and cancellation cleanup tests remain in place.

No model weights, license metadata, database schema, or provider contract were changed.

## Automated acceptance gates

| Gate | Expected evidence |
|---|---|
| Pinned artifact | exact SHA-256 and accepted size range |
| Partial download | `.part` removed after failure/cancellation |
| Safe replacement | old verified model remains usable until new payload is verified |
| Crash recovery | verified previous model restored after interrupted publication |
| Local inference | no cloud credential or network call required after provisioning |
| Regression | Android validation and Qwen evidence acceptance pass on the same code lineage |

## Physical-device acceptance — still required

CI on an x86_64 emulator or successful ARM64 native compilation is not proof of on-device inference. The following must be run on the actual POCO M4 Pro / Android 13 / ARM64 before Phase 2 can be marked fully accepted:

1. Install the model through the app UI and verify the displayed download progress.
2. Interrupt a download; confirm the partial file is cleaned and retry succeeds.
3. Verify the installed model hash and ensure no API key is requested for normal chat.
4. Enable airplane mode and complete Persian and English conversations.
5. Confirm no outbound model-provider request is made during local inference.
6. Cancel generation, background/resume the app, and restart the phone; verify the model remains usable.
7. Record token throughput, peak memory, thermal behavior, and battery impact.
8. Confirm the app recovers safely from low-memory termination during model loading or generation.

A test APK is intentionally not built in this phase: the current instruction is to avoid unnecessary APK builds. The device gate will require one purpose-built test APK only when the user is ready to perform the physical acceptance.

## Exit decision

The software-side replacement and recovery implementation is complete. Phase 2 remains **implementation-complete / acceptance-pending** until the current CI run passes and the physical-device checks above are recorded. No production APK, release, or phone installation is implied.
