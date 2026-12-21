# Android Runtime Port — Tesltec

## Scope and pinned source

This document tracks delivery step 1 only: booting the pinned Aether Alpine ARM64 runtime and, after Alpine/Node acceptance, connecting the Pi Bridge inside Tesltec on Android 13 and later.

Upstream Aether is pinned to commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9` under GPL-3.0. CI verifies the Alpine payload against upstream Git blob hashes and rebuilds the upstream Pi Bridge.

## Android 13+ PRoot host strategy

Aether targets API 28 because it executes a PRoot binary copied into writable app storage. Tesltec retains `targetSdk = 35`; it must not copy an executable into writable `filesDir` or silently downgrade its target SDK.

The ARM64 PRoot ELF is packaged as `jniLibs/arm64-v8a/libproot.so` and legacy JNI library extraction is enabled. Android extracts it into `ApplicationInfo.nativeLibraryDir`. `AlpineRuntimeHost` launches that binary through `/system/bin/linker64`. The loader, `libtalloc.so.2`, RootFS and mutable workspaces remain in app-private storage. CI checks the PRoot ELF machine type is AArch64 and generates a SHA-256 manifest for the native payload and Alpine assets.

This is a candidate target-SDK-compatible strategy, not yet device-proven. Physical-device testing must establish that Android 13+ permits this exact linker/nativeLibraryDir launch path for the packaged PRoot ELF. If it fails, do not lower target SDK; evaluate a different maintained Android runtime host.

## Alpine installation and process host

`app/src/main/java/ai/tesltec/app/runtime/AlpineRuntimeHost.kt` currently implements:

- ARM64 ABI check and SHA-256 verification of PRoot, loader, libtalloc and compressed RootFS.
- RootFS extraction into a staging directory using Apache Commons Compress.
- Path traversal rejection, bounded entry count/expanded size, symlink target checks, hard-link checks and delayed directory mode application.
- Required Alpine marker validation before promotion.
- Previous-install backup and directory rename promotion; a failed promotion attempts rollback, and startup recovery restores a known-good backup after process death during promotion.
- Android/VPN DNS discovery and guest resolver updates, preserving later user-edited resolver files.
- PRoot launch through `linker64`, with explicit guest binds for `/dev`, `/proc`, `/sys` and an isolated per-project `/workspace`.
- Minimal environment configuration and bounded process output.
- Alpine `apk` bootstrap and verification for Node.js >= 22.19.0 plus npm.

No phone automation is started by the runtime host.

## Current verified state (CI run 47)

- GitHub Actions run 47 completed successfully.
- Pinned Aether/Alpine asset provisioning and hash verification passed.
- Unit tests passed.
- Debug app APK and Android instrumentation APK both compiled and were uploaded in artifact `tesltec-device-test-bundle`.
- The user installed and opened the app on the target phone.
- **No Alpine/Node instrumentation test has yet run on the physical phone.** A screenshot of the app opening proves installation and initial UI launch only; it does not prove PRoot, Alpine or Node execution.

## Physical-device acceptance procedure

Use a physical ARM64 Android 13+ device and a computer with Android Platform Tools (ADB). Enable Developer options and USB debugging, connect by USB, and confirm `adb devices` lists the device as `device`.

Install both APKs from the CI artifact (extract the ZIP first):

```bash
adb install -r app-debug.apk
adb install -r app-debug-androidTest.apk
```

Run the instrumentation suite:

```bash
adb shell am instrument -w ai.tesltec.app.test/androidx.test.runner.AndroidJUnitRunner
```

Expected tests:
1. `alpineRootfsBootsAndExecutesOnDevice`: executes `uname -m`, reads `/etc/alpine-release`, and confirms guest uid 0.
2. `nodeRuntimeMeetsPiMinimumVersion`: bootstraps Node through Alpine `apk` if needed and verifies Node >= 22.19.0.

The Node test needs working network access to the configured Alpine package repositories if Node is not already present. Preserve the full ADB output and share it for diagnosis. A successful app launch alone is not acceptance.

After these pass, separately verify force-stop/relaunch reuse and interrupted-install recovery. Only then implement Pi Bridge transport and test ping/handshake, one harmless request, response parsing and cancellation on-device.

## Exit criteria for step 1

Step 1 is complete only when CI succeeds, the APK installs on a physical ARM64 Android 13+ device, PRoot starts from `nativeLibraryDir`, Alpine executes commands, Node.js >= 22.19.0 is verified, restart/recovery behavior is checked, and Pi Bridge ping/handshake, a simple request and cancellation pass on-device. Until then, do not start step 2.
