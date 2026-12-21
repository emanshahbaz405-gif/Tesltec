# Multi-provider model engine

## Implemented foundation

- Provider-neutral `ModelProvider` contract.
- HTTP adapters for OpenAI Chat Completions, Anthropic Messages, Google Gemini and OpenAI-compatible services.
- Request-time credential resolution through `ApiKeySource`; secrets are not embedded in provider configuration.
- HTTPS-only endpoint validation, bounded prompt/response sizes, finite timeouts and disabled automatic retries.
- SSE streaming and provider-specific delta extraction.
- Compose chat integration with provider status, user cancellation, prompt restoration and transient partial-answer marking.

## Current state: in progress; aggregate CI failed

CI run 75 (commit `c1ce57fee2120d764d39d029c35eb48f2bc42361`) failed in `cancellingRequestCancelsUnderlyingHttpCallPromptly`. The failure was an OkHttp `IOException` escaping during cancellation. The upstream Pi Bridge test suite in the same run passed 57/57, but this does not change the Kotlin CI failure.

A follow-up change on main attempts to translate OkHttp's cancellation-induced IOException into structured coroutine cancellation. It is not accepted until the next aggregate CI run confirms the test passes.

## Required test matrix

- Separate request-shape and streaming checks for OpenAI, Anthropic, Gemini and OpenAI-compatible endpoints.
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
