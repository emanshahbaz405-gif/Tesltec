# Third-party notices

## Aether

Tesltec selectively adapts source code from [Aether](https://github.com/Zhou-Shilin/Aether).
- Upstream repository: https://github.com/Zhou-Shilin/Aether
- Upstream license: GNU General Public License v3.0 (GPL-3.0).
- Pinned upstream revision for the Pi bridge and ARM64 Alpine runtime assets: `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9`.
- Adapted source: `core/src/main/java/ai/tesltec/core/agent/pi/PiBridgeProtocol.kt` (package namespace changed; protocol implementation retained).
- CI retrieves the upstream `pi-bridge` source and Alpine ARM64 runtime payload from that immutable revision, verifies each downloaded file against its Git blob SHA, and rebuilds the bridge bundle with Node 22.19.0.
- The resulting runtime and bridge assets are packaged into the Tesltec APK by the Android build workflow.
- The complete upstream license is included in LICENSE.
- Distribution of covered binaries must comply with GPL-3.0, including source availability and preservation of notices.

## Scope of current extraction

The Aether Pi bridge source and ARM64 Alpine runtime payload are pinned and provisioned reproducibly in CI. Tesltec now contains an initial Android Alpine host and staged RootFS installer that launch PRoot from Android's extracted native-library directory while retaining targetSdk 35. This implementation has not yet passed CI for the latest revision or a physical-device run. The Pi process transport, JSONL handshake/request/cancellation integration and on-device end-to-end acceptance remain pending. The Pi agent runner, Aether extensions, browser automation, Shizuku and Accessibility integrations are not enabled by this change.

## Gradle Wrapper

The Gradle Wrapper scripts and wrapper JAR are distributed under the Apache License, Version 2.0, as provided by the Gradle project. The wrapper distribution is configured to download Gradle 8.13 from the official Gradle distribution service. See the Apache-2.0 license at https://www.apache.org/licenses/LICENSE-2.0.


## Apache Commons Compress

Tesltec uses Apache Commons Compress 1.27.1 for bounded TAR/GZIP RootFS extraction. It is distributed under the Apache License, Version 2.0: https://www.apache.org/licenses/LICENSE-2.0.


## Tesseract4Android and Tesseract language data

Tesltec uses [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) version 4.9.0, which bundles Tesseract OCR 5.5.1 and Leptonica 1.85.0 through its Android library. The library is distributed under Apache License 2.0. The Standard (single-threaded) variant is used to limit concurrent CPU and memory pressure on mobile devices.

The Persian (`fas`) and English (`eng`) LSTM language models are from [tesseract-ocr/tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast), pinned to revision `87416418657359cb625c412a48b6e1d6d41c29bd`. Their SHA-256 hashes and expected byte lengths are pinned in `app/build.gradle.kts` and checked again before installation into app-private storage. The tessdata_fast repository is licensed under Apache License 2.0. Models are bundled in the Android application, so OCR works offline after installation.
