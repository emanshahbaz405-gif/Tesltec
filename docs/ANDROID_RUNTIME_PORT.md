# Android Runtime Port — Tesltec

## Scope
Only delivery step 1 is covered here: booting the pinned Aether Alpine ARM64 runtime and Pi bridge inside Tesltec on Android. Later delivery steps remain blocked until on-device runtime tests pass.

Upstream Aether is pinned to commit 734b4e8b3ce5e8bd40cfa8e548046270ea5832d9 under GPL-3.0. CI currently verifies the Alpine payload and rebuilds the upstream Pi bridge.

## Verified upstream runtime design
- Android /system/bin/linker64 launches the ARM64 PRoot executable.
- PRoot, its loader and libtalloc.so.2 are host-side runtime files.
- Alpine ARM64 rootfs is extracted into app-private storage.
- PRoot binds /dev, /proc, /sys and a project workspace.
- Node.js and npm are installed inside Alpine with apk; Pi Bridge runs inside that guest.
- Kotlin communicates with bridge.mjs over JSONL stdin/stdout.

Tesltec SecurePiRuntime is not this host yet. It expects filesDir/tesltec/runtime/bin/node and pi-bridge/dist/bridge.mjs. CI currently provisions bridge assets, not a standalone Node executable. The current runtime therefore cannot start Pi.

## Android execution compatibility blocker
Aether's Gradle configuration explicitly targets API 28 and comments that Android blocks execve of executables placed in writable app-private storage for apps targeting API 29 or later. Tesltec currently targets API 35.

Consequently, copying PRoot into filesDir and setting its executable bit is not a valid port strategy for Tesltec as currently configured. Do not silently lower targetSdk to 28: that creates a compatibility and distribution-policy regression.

### Required implementation direction
Preserve Tesltec's target SDK unless a tested alternative proves otherwise. Investigate packaging PRoot as an Android native-library payload under jniLibs/arm64-v8a, with the required extraction/linker configuration, so it resides in the app's native library directory. Keep mutable rootfs, workspace, loader data and user files in private app storage. Verify this execution path on supported Android versions before adopting it. If it is not viable, evaluate a maintained Android-compatible runtime host rather than shipping an undocumented target-SDK downgrade.

## Required port components
1. Runtime payload packaging: retain upstream commit and Git blob SHA checks; package PRoot through a target-SDK-compatible location; validate ABI and payloads.
2. Atomic installer: stage extraction; reject absolute paths, traversal and unsafe archive entries; preserve required modes and symlinks; verify before promotion; recover from interruption; never delete the last known-good runtime before replacement is ready.
3. Alpine host: launch PRoot through Android's supported linker path; bind only required mounts and project workspace; use an allowlisted environment; enforce project isolation and canonical-path checks; install and verify Node.js >= 22.19.0 and npm.
4. Pi Bridge transport: install the CI-built bridge into the guest; start Node and bridge.mjs through Alpine; use bounded JSONL framing, separate stdout/stderr readers, secret redaction, timeouts and reliable cancellation. Runtime startup must not enable phone automation.

## On-device acceptance
- Test on a physical ARM64 Android device, not only in Gradle CI.
- Bootstrap Alpine from bundled assets.
- Run uname -m, read /etc/alpine-release, and verify Node.js >= 22.19.0.
- Start Pi Bridge and complete its ping/handshake with the pinned versions.
- Send one harmless test request, receive a valid JSONL response, cancel a request and confirm the child process exits.
- Repeat after app restart and after an interrupted-install simulation.

## CI state observed
Workflow run #19 (commit 72c9b9c56a666117fcd446eb50b4ece0f214aa14) passed Android SDK setup and pinned Alpine/Pi Bridge provisioning, but the Gradle unit-test/assemble step failed. GitHub's job summary was available, but its temporary log download returned a missing-blob response, so the cause is not established. No APK artifact was uploaded. Do not report this run as a successful build.

## Exit criteria
Step 1 is complete only when CI tests pass, a debug APK artifact is uploaded, the APK installs on a physical ARM64 Android device, Alpine executes commands, Node version validation passes, and Pi Bridge ping/handshake, a simple request and cancellation all pass on-device. Until then, do not start step 2.