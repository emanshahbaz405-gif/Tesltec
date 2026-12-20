# Multi-provider model engine

## Implemented foundation

- One provider-neutral `ModelProvider` interface.
- HTTP adapter for OpenAI Chat Completions, Anthropic Messages, Google Gemini generateContent and OpenAI-compatible endpoints.
- Provider/model selection through immutable `ProviderConfig`.
- Credentials are resolved at request time through `ApiKeySource`; no API key is embedded in source or provider configuration.
- HTTPS-only endpoint validation, bounded prompt/response sizes, finite timeouts and disabled automatic retries.
- Error responses expose HTTP status only, not provider response bodies that might contain sensitive diagnostics.
- The Persian Android chat screen uses the provider adapter and encrypted API-key vault.
- The settings UI now offers OpenAI-compatible provider selection and a persisted HTTPS endpoint field, passed to the adapter only for that provider.

## Current work

The multi-provider step is in progress. The next implementation slices are:
1. Add automated adapter tests for endpoint validation, request serialization and response extraction across all provider formats.
2. Add streaming response support with bounded incremental parsing and cancellation that closes the active HTTP call.
3. Connect streaming and cancellation to the Compose chat UI without losing persisted conversation consistency.
4. Improve provider settings validation and clarify model/endpoint requirements.

## Provider caveats

- OpenAI-compatible services must expose the Chat Completions request/response shape.
- Custom endpoints must use HTTPS. Private/self-hosted endpoints may require a deliberate per-endpoint trust policy.
- Provider model IDs are supplied by settings and are not assumed to be interchangeable.
- Do not log API keys, authorization headers, full provider response bodies or prompts by default.

## Runtime dependency boundary

Provider UI/streaming work can proceed independently of the physical Alpine validation. Pi Bridge integration and phone-runtime dependent work remain blocked until the ARM64 Android 13+ Alpine/Node instrumentation suite passes on a physical device.
