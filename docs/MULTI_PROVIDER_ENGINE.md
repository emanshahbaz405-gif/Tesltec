# Multi-provider model engine

## Implemented foundation

- Provider-neutral `ModelProvider` contract.
- HTTP adapters for OpenAI Chat Completions, Anthropic Messages, Google Gemini and OpenAI-compatible services.
- Request-time credential resolution through `ApiKeySource`; secrets are not embedded in provider configuration.
- HTTPS-only endpoint validation, bounded prompt/response sizes, finite timeouts and disabled automatic retries.
- SSE streaming and provider-specific delta extraction.
- Compose chat integration with provider status, user cancellation, prompt restoration and transient partial-answer marking.

## Current state: in progress

The implementation is not accepted until aggregate CI is green. At main commit `128a8df2550de2513a30f26e524ea9ee969e6b41`, CI run 71 failed in `cancellingRequestCancelsUnderlyingHttpCallPromptly`. The disconnect test passed in that run. Do not describe cancellation as verified until the failing case is fixed and rerun successfully.

## Required test matrix

- Separate streaming/request-shape checks for OpenAI, Anthropic, Gemini and OpenAI-compatible endpoints.
- Cancellation closes the active OkHttp call promptly and is surfaced as coroutine cancellation, not an unhandled transport IOException.
- Independent connect/read timeout behavior.
- Mid-stream disconnect after at least one valid emitted delta.
- Provider error events, JSON error payloads, malformed JSON and non-event-stream content type.
- Invalid HTTPS endpoint, unsupported query, malformed host/port and invalid model identifier.
- UI provider status after success, cancellation, timeout, network failure and provider switch.
- Partial assistant text is not committed as a final conversation message; manual retry preserves the prompt without duplicating history.

## Design constraints

- Do not add automatic retries: a partially delivered response could otherwise be duplicated.
- Do not persist partial assistant text as a successful response.
- Do not log prompts, credentials, authorization headers or full provider error bodies.
- Keep provider streaming independent of the physical Alpine Runtime gate.
- Keep APK packaging deferred until all requested implementation and CI stages are accepted.
