# Tesltec

**The Eye of Sorrow Intelligence** — Android-first personal AI assistant.

This repository is the independent Tesltec Android project. The current scaffold is an early UI and architecture baseline; it is not yet a functional AI assistant and does not yet connect to a model provider.

## Current scope
- Android APK only (Kotlin + Jetpack Compose)
- Persian-first interface, RTL-ready
- Modular core contracts for agents, model providers, memory, tasks and tool permissions
- No hardcoded API keys
- Destructive and sensitive tools require explicit approval by policy

## Modules
- `app`: Android application and UI
- `core`: provider-neutral agent, memory, task and security contracts
- `tools`: permission-aware tool contracts
- `docs`: architecture and Aether reuse notes

## Build prerequisites
- Android Studio with JDK 17
- Android SDK 36
- Gradle 8.13+ compatible wrapper (wrapper files are not included yet)

Open this directory in Android Studio and allow Gradle sync. Build has not been run as part of this initial scaffold.

## Licensing and upstream attribution

This repository includes an adapted component from Aether under GPL-3.0. See LICENSE, THIRD_PARTY_NOTICES.md and docs/AETHER_EXTRACTION_REGISTER.md. The current Pi extraction is limited to the standalone JSONL protocol; the Aether runtime and Node bridge are not yet included.

## Important
The first screen is a UI shell. The chat button is intentionally not wired to a model yet. Provider integration, Room persistence, secure credential storage, MCP and Aether runtime extraction are subsequent steps.
