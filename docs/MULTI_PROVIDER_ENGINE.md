# Multi-provider model engine

## Implemented foundation

- Provider-neutral `ModelProvider` contract.
- HTTP adapters for OpenAI Chat Completions, Anthropic Messages, Google Gemini and OpenAI-compatible services.
- Request-time credential resolution through `ApiKeySource`; secrets are not embedded in provider configuration.
- HTTPS-only endpoint validation, bounded prompt/response sizes, finite timeouts and disabled automatic retries.
- SSE streaming and provider-specific delta extraction.
- Compose chat integration with provider status, user cancellation, prompt restoration and transient partial-answer marking.
- Cancellation handling translates an OkHttp cancellation-induced `IOException` into coroutine cancellation when the coroutine is no longer active.

## Latest recorded validation

- Android validation run 95: [GitHub Actions](https://github.com/emanshahbaz405-gif/Tesltec/actions/runs/51000707649)
- Commit tested: `1f38ce0fb72642dd134d20465b031977b027988e`
- Result: **success** (2026-12-22).
- The run validates the source at that commit. Later responsive Compose UI edits must receive their own validation before being treated as compiled or accepted.

## Remaining acceptance

1. Preserve and verify cancellation behavior under repeated cancellation, disconnect and timeout conditions.
2. Keep independent request-shape and streaming contract coverage for OpenAI, Anthropic, Gemini and OpenAI-compatible endpoints.
3. Exercise invalid HTTPS endpoint, unsupported query, malformed host/port and invalid model identifiers.
4. Exercise connect/read timeout, mid-stream disconnect after a valid delta, provider error events, malformed JSON and non-SSE content type.
5. Verify provider status transitions and status restoration when switching providers.
6. Verify partial assistant text is not committed as a final conversation message and manual retry does not duplicate history.
7. Re-run aggregate CI after the current UI changes and require a successful conclusion.

## Design constraints

- Do not add automatic retries: a partially delivered response could otherwise be duplicated.
- Do not persist partial assistant text as a successful response.
- Do not log prompts, credentials, authorization headers or full provider error bodies.
- Keep provider streaming independent of the physical Alpine Runtime gate.
- Keep APK packaging deferred until all requested implementation and CI stages are accepted.
