# Multi-provider model engine

## Implemented foundation

- One provider-neutral `ModelProvider` interface.
- HTTP adapter for OpenAI Chat Completions, Anthropic Messages, Google Gemini generateContent and OpenAI-compatible endpoints.
- Provider/model selection through immutable `ProviderConfig`.
- Credentials are resolved at request time through `ApiKeySource`; no API key is embedded in source or provider configuration.
- HTTPS-only endpoint validation, bounded prompt/response sizes, finite timeouts and disabled automatic retries.
- Error responses expose HTTP status only, not provider response bodies that might contain sensitive diagnostics.

## Not yet connected to the UI

This adapter is a core transport, not yet the app's active chat engine. A credential vault implementation, provider settings screen, conversation persistence and user-visible streaming/cancellation remain subsequent steps.

## Provider caveats

- OpenAI-compatible services must expose the Chat Completions request/response shape.
- Custom endpoints must use HTTPS. Private/self-hosted endpoints may require a deliberate per-endpoint trust policy.
- Provider model IDs are supplied by settings and are not assumed to be interchangeable.
- Streaming is deferred until the request/response lifecycle and cancellation behavior are integrated.
