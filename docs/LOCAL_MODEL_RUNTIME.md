# Local ARM64 model runtime — implementation decision

**Status:** local provider and ARM64 native build are implemented; physical-device inference pilot remains pending.

## Acceptance target

- Device: POCO M4 Pro (4G), model 2201117PG, Android 13, ARM64.
- First backend: llama.cpp native CPU through JNI. The app must not start a local HTTP server or depend on a cloud API for local inference.
- Initial model: Qwen3-0.6B GGUF, Q4_0, downloaded separately into app-private storage.
- Initial runtime limits: 2,048-token context, batch 128, at most four CPU threads. These are conservative pilot settings, not measured performance claims.
- Initial execution path: CPU only. Do not assume Mali-G57 GPU acceleration is available through Vulkan/OpenCL.
- The model is not bundled into the APK. Download is user initiated, streamed to a temporary file, SHA-256 verified, and atomically renamed only after verification.

## Pinned upstream inputs

- llama.cpp source commit: `5090ef2882aa8c665218b633b840ef48afd186c0`.
- Qwen3 model source: `ggml-org/Qwen3-0.6B-GGUF`, file `Qwen3-0.6B-Q4_0.gguf`.
- Published model SHA-256: `da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4`.
- Published file size: approximately 429 MB.
- Model license: Apache-2.0. Preserve upstream attribution and license notices.

## Native build configuration

The Android native target must support `arm64-v8a` and `x86_64` so emulator CI can install the app. KleidiAI is enabled only for `arm64-v8a`; x86_64 is a CI compatibility build. The portable Android build uses:

- `GGML_NATIVE=OFF`
- `GGML_OPENMP=OFF`
- `GGML_LLAMAFILE=OFF`
- `LLAMA_OPENSSL=OFF`
- `GGML_CPU_KLEIDIAI=ON` for ARM64 only

Do not add global `-march` flags. llama.cpp performs runtime CPU feature selection.

## Provider architecture

The local backend must implement the existing provider-neutral `ModelProvider` contract. HTTP adapters remain independent and optional. The app selects either the local JNI engine or an HTTP provider through the shared ModelProvider contract. Local mode must never ask for an API key; a dedicated provider-factory abstraction has not yet been extracted.

The JNI boundary must:
- own model/context/sampler lifetimes and serialize access to a model instance;
- stream UTF-8-safe token fragments;
- observe coroutine cancellation during generation;
- enforce prompt, context and output-token bounds;
- avoid logging prompts, model output or credentials;
- free native resources when the provider is closed.

## Current implementation gaps

- Local mode is the default on fresh installs. An explicitly saved cloud preference is preserved.
- LocalModelProvider.stream currently inherits the generic ModelProvider fallback, so local generation is delivered as one completed chunk rather than token-by-token streaming.
- The JNI load configuration uses a fixed 2,048-token context and four threads. Prompt assembly currently has a character limit, not tokenizer-aware budgeting; long history or retrieved documents can exceed the effective context and must be bounded before acceptance.
- The generic provider abstraction is in place, but provider selection is currently performed in the Android chat flow rather than a separately tested provider factory.

## Device pilot gates

A successful native compile is not proof of on-device inference. Before accepting the pilot, measure available RAM and free storage on the phone, then verify model download/hash, model load, Persian and English prompts, cancellation, app background/resume, low-memory stability and inference with networking disabled. Record token throughput and peak memory rather than assuming them.

The final Runtime acceptance remains a separate stage and requires the actual POCO M4 Pro. No APK is considered accepted merely because CI compiles native code.

## Evidence

- llama.cpp Android build instructions: https://github.com/ggml-org/llama.cpp/blob/5090ef2882aa8c665218b633b840ef48afd186c0/docs/android.md
- llama.cpp Android/ARM64 build options and KleidiAI: https://github.com/ggml-org/llama.cpp/blob/5090ef2882aa8c665218b633b840ef48afd186c0/docs/build.md
- Model file and published SHA-256: https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/blob/main/Qwen3-0.6B-Q4_0.gguf
