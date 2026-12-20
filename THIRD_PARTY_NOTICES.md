# Third-party notices

## Aether

Tesltec selectively adapts source code from [Aether](https://github.com/Zhou-Shilin/Aether).
- Upstream repository: https://github.com/Zhou-Shilin/Aether
- Upstream license: GNU General Public License v3.0 (GPL-3.0).
- Upstream revision used for the initial protocol extraction: main, inspected 2026-12-21.
- Adapted source: core/src/main/java/ai/tesltec/core/agent/pi/PiBridgeProtocol.kt.
- Adaptation: package namespace changed; protocol implementation retained.
- The complete upstream license is included in LICENSE.
- Distribution of covered binaries must comply with GPL-3.0, including source availability and preservation of notices.

## Scope of current extraction

Only the standalone JSONL bridge protocol implementation has been copied at this stage. The Pi agent runner, Node bridge, Alpine runtime, extensions, browser automation, Shizuku and Accessibility integrations have not been copied or enabled.

Aether's THIRD_PARTY_NOTICES.md also documents iSH/Alpine components used by Aether. Those components are not included in this extraction and are not represented as Tesltec dependencies.

## Gradle Wrapper

The Gradle Wrapper scripts and wrapper JAR are distributed under the Apache License, Version 2.0, as provided by the Gradle project. The wrapper distribution is configured to download Gradle 8.13 from the official Gradle distribution service. See the Apache-2.0 license at https://www.apache.org/licenses/LICENSE-2.0.
