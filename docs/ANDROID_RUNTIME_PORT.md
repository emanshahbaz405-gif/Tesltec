# Android Runtime Port — Tesltec

## Scope and pinned source

This document tracks the Android ARM64 Alpine/Node Runtime and the later Pi Bridge integration gate. Upstream Aether is pinned to commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9` under GPL-3.0. CI verifies the Alpine payload against upstream Git blob hashes and builds a pinned Pi Bridge bundle.

## Android 13+ PRoot host strategy

Aether targets API 28 because it executes a PRoot binary copied into writable app storage. Tesltec retains `targetSdk = 35`; it must not copy an executable into writable `filesDir` or silently downgrade its target SDK.

The ARM64 PRoot ELF is packaged as `jniLibs/arm64-v8a/libproot.so` and extracted into `ApplicationInfo.nativeLibraryDir`. `AlpineRuntimeHost` launches it through `/system/bin/linker64`. The loader, `libtalloc.so.2`, RootFS and mutable workspaces remain in app-private storage. CI checks the PRoot ELF machine type and generates a SHA-256 manifest.

This is a candidate target-SDK-compatible strategy, not yet device-proven. Physical-device testing must establish that Android 13+ permits this exact linker/nativeLibraryDir launch path. If it fails, do not lower target SDK; evaluate a maintained alternative Android runtime host.

## Alpine installation and process host

`AlpineRuntimeHost.kt` implements:
- ARM64 ABI and SHA-256 checks for PRoot, loader, libtalloc and compressed RootFS.
- Bounded RootFS extraction with path traversal and symlink/hard-link checks.
- Staging/backup directory promotion, rollback and startup recovery.
- Android/VPN DNS discovery and guest resolver updates.
- PRoot launch through linker64 with `/dev`, `/proc`, `/sys` and per-project workspace binds.
- Minimal environment configuration and bounded process output.
- Alpine `apk` bootstrap and verification for Node.js >=22.19.0.

## Current acceptance state

CI provisioning has successfully fetched and verified the pinned ARM64 runtime assets in recent runs. The latest main CI run recorded in the status report failed in the multi-provider Cancellation unit test. The app was previously installed and opened on the user's phone, but that proves only app installation and initial UI launch.

**Not yet verified on a physical device:** PRoot launch, Alpine commands, Node bootstrap/version, restart reuse and interrupted-install recovery. These remain mandatory acceptance gates.

## Physical-device acceptance procedure

Use a physical ARM64 Android 13+ device and a computer with Android Platform Tools (ADB). Enable USB debugging, connect the device and confirm `adb devices` lists it as `device`.

Install the app and instrumentation APKs only when a planned Runtime validation build is authorized after the current no-APK stages. Then run:

```bash
adb shell am instrument -w ai.tesltec.app.test/androidx.test.runner.AndroidJUnitRunner
```

Expected tests:
1. `alpineRootfsBootsAndExecutesOnDevice`: executes `uname -m`, reads `/etc/alpine-release` and confirms guest uid 0.
2. `nodeRuntimeMeetsPiMinimumVersion`: bootstraps Node through Alpine `apk` if needed and verifies Node >=22.19.0.

Preserve full ADB output. After these pass, separately verify force-stop/relaunch reuse and interrupted-install recovery.

## Exit criteria

Runtime is accepted only when CI is green, the app/instrumentation package is installed on a physical ARM64 Android 13+ device, PRoot launches from nativeLibraryDir, Alpine executes commands, Node >=22.19.0 is verified, restart/recovery is checked, and the results are recorded. Pi Bridge integration remains blocked until then.
