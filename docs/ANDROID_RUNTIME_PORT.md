# Android Runtime Port — Tesltec

## Scope and pinned source

This document tracks delivery step 1 only: booting the pinned Aether Alpine ARM64 runtime and Pi Bridge inside Tesltec on Android 13 and later. Later delivery steps remain blocked until the runtime is verified on a physical device.

Upstream Aether is pinned to commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9` under GPL-3.0. CI verifies the Alpine payload against upstream Git blob hashes and rebuilds the upstream Pi Bridge.

## Android 13+ PRoot host strategy

Aether targets API 28 because it executes a PRoot binary copied into writable app storage. Tesltec retains `targetSdk = 35`; it must not copy an executable into writable `filesDir` or silently downgrade its target SDK.

The current implementation packages the ARM64 PRoot ELF as `jniLibs/arm64-v8a/libproot.so` and enables legacy JNI library extraction. Android should extract it into `ApplicationInfo.nativeLibraryDir`. `AlpineRuntimeHost` launches that binary through `/system/bin/linker64`. The loader, `libtalloc.so.2`, RootFS and mutable workspaces remain in app-private storage. CI checks the PRoot ELF machine type is AArch64 and generates a SHA-256 manifest for the native payload and Alpine assets.

This is a candidate target-SDK-compatible strategy, not yet device-proven. The physical-device test must establish that Android 13+ permits this exact linker/nativeLibraryDir launch path for the packaged PRoot ELF. If it fails, do not lower target SDK; evaluate a different maintained Android runtime host.

## Alpine installation and process host

`app/src/main/java/ai/tesltec/app/runtime/AlpineRuntimeHost.kt` currently implements:

- ARM64 ABI check and SHA-256 verification of PRoot, loader, libtalloc and compressed RootFS.
- RootFS extraction into a staging directory using Apache Commons Compress.
- Path traversal rejection, bounded entry count/expanded size, symlink target checks, hard-link checks and delayed directory mode application.
- Required Alpine marker validation before promotion.
- Previous-install backup and directory rename promotion; a failed promotion attempts rollback, and startup recovery restores a known-good backup after process death during promotion.
- Android/VPN DNS discovery and atomic guest resolver updates, preserving later user-edited resolver files.
- PRoot launch through `linker64`, with explicit guest binds for `/dev`, `/proc`, `/sys` and an isolated per-project `/workspace`.
- Minimal environment configuration and bounded process output.
- Alpine `apk` bootstrap and verification for Node.js >= 22.19.0 plus npm.

No phone automation is started by the runtime host.

## Current implementation boundary

The host and installer code is committed, and physical-device instrumentation tests are present at:

`app/src/androidTest/java/ai/tesltec/app/runtime/AlpineRuntimeHostInstrumentedTest.kt`

The tests cover Alpine boot (`uname -m`, release, guest uid) and Node version bootstrap. CI compiles these instrumentation tests but does not execute them: the required PRoot payload is ARM64 and the acceptance target is a physical ARM64 Android 13+ device.

The existing `SecurePiRuntime` still expects a standalone Node binary in `filesDir` and is not the Alpine host. Do not treat it as the Pi transport implementation. Pi Bridge still needs a dedicated transport using the Alpine host, bridge asset installation into the guest, JSONL framing, ping/handshake, request/response and cancellation tests.

## Physical-device acceptance procedure

1. Build and install the debug APK on a physical ARM64 device running Android 13 or later.
2. Run `AlpineRuntimeHostInstrumentedTest.alpineRootfsBootsAndExecutesOnDevice`.
3. Run `AlpineRuntimeHostInstrumentedTest.nodeRuntimeMeetsPiMinimumVersion` with working network access to the configured Alpine package repositories.
4. Force-stop and relaunch the app; verify the installed RootFS is reused and can still execute.
5. Simulate an interrupted installation in a disposable test install and verify the previous known-good runtime remains recoverable.
6. Only after these pass, implement Pi Bridge transport and test ping/handshake, one harmless request, response parsing and cancellation.

## CI state

CI is triggered on each main-branch change. Check the [Android build workflow](https://github.com/emanshahbaz405-gif/Tesltec/actions/workflows/android-build.yml) for the latest run. Intermediate runs may be cancelled when a newer commit is pushed. No successful APK artifact or physical-device run has yet been confirmed.

## Exit criteria for step 1

Step 1 is complete only when CI tests pass, a debug APK artifact is uploaded, the APK installs on a physical ARM64 Android 13+ device, the PRoot host starts from `nativeLibraryDir`, Alpine executes commands, Node.js >= 22.19.0 is verified, and Pi Bridge ping/handshake, a simple request and cancellation all pass on-device. Until then, do not start step 2.
