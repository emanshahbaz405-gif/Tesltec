# Phase 1 — Qwen Evidence Extraction and Deterministic Decisions

**Baseline:** \`9e1ceb6fb6a66224c6022df7f1130a6a13406ec4\`  
**Implementation commit:** recorded separately in Git history after this document's baseline.

## Goal

Separate three concerns that were previously coupled in one Qwen-generated JSON response:

1. Preserve and identify source evidence.
2. Extract a date candidate from each source independently.
3. Validate event type and calendar, then calculate agreement/conflict in deterministic code.

Qwen is not responsible for deciding whether the documents conflict, choosing a winning date, or generating the final machine decision.

## New processing contract

For each source independently:

- The source is wrapped as untrusted evidence.
- The model is asked to return exactly one date token (or `NOT_FOUND` when no candidate exists). No prefix, prose, or additional token is accepted; the application verifies the date against that source's deterministic candidate.
- The application checks that the returned date is an actual date candidate in that exact source.
- Local event classification distinguishes installation from printing, publication, revision, inspection, manufacture and delivery.
- Ambiguous, unsupported or invalid date forms are rejected; they are not repaired or guessed.
- The original date spelling, raw candidate and a short exact evidence excerpt are retained for accepted and rejected candidates; a rejected candidate is never promoted to an accepted date.
- Persian digits are normalized for parsing while the original source spelling remains unchanged.
- Jalali dates are converted to a Gregorian comparison value; this value does not overwrite the source date.

The deterministic aggregate result is one of:

| State | Meaning |
|---|---|
| \`AGREEMENT\` | All accepted installation dates normalize to one value. |
| \`CONFLICT\` | At least two accepted installation dates normalize to different values and no source is incomplete. |
| \`INCOMPLETE\` | A source is ambiguous, malformed, unsupported, rejected, or the source set was truncated. |
| \`NOT_FOUND\` | No supported installation date was found and no ambiguous date candidate remains. |

A conflict is never converted to an agreed date. If evidence is incomplete, the system does not downgrade that uncertainty to agreement or conflict.

## Test separation

### Deterministic contract and aggregation tests

\`core/src/test/java/ai/tesltec/core/knowledge/SourceDateComparisonTest.kt\` covers:
- source isolation and no cross-source borrowing;
- Gregorian and Jalali calendar validation;
- equivalent Jalali/Gregorian dates;
- conflict and agreement decisions;
- print/revision/delivery date exclusion;
- missing and ambiguous dates;
- unsupported Persian month-name dates;
- hostile document instructions;
- malformed model output;
- incomplete source sets.

These tests use scripted providers. They test application correctness without running a language model.

### Real Qwen extraction tests

\`app/src/androidTest/java/ai/tesltec/app/runtime/SourceDateComparisonQwenTest.kt\` runs the pinned Qwen model against independent English and Persian sources. The model only extracts a source-local candidate using a date-only response format; the deterministic validator checks exact equality against the independently classified source candidate. The same deterministic validator and aggregator make the final decision.

### Legacy evidence-format tests retained

The existing \`QwenEvidenceContractTest\`, \`QwenEvidenceAcceptanceTest\`, \`EvidenceAnswerEvaluatorTest\`, \`EvidenceGroundingInstrumentedTest\` and prompt-shape diagnostics are retained. The contract test continues to cover the prior JSON shape for compatibility and regression visibility; it is not the authority for cross-source conflict decisions.

\`QwenEvidenceCheck.run\` now uses the per-source extraction path and deterministic aggregation. It no longer asks Qwen to calculate the conflict flag or unique installation date. Its legacy JSON prompt/judge helpers remain for the existing contract tests.

## Product-path integration

\`ProjectKnowledgeContextBuilder.compareInstallationDates\` is the project-scoped consumer. It activates only for explicit installation-date questions, reads only the active project's stored documents (up to the store cap of 200), and adds a bounded evidence result to the prompt context. More than eight candidate documents or reaching the 200-document listing cap yields \`INCOMPLETE\`; documents are not silently dropped.

\`MainActivity\` passes the selected provider to this path and appends the deterministic result to the model context for direct chat, specialist steps and synthesis. It then appends the same deterministic evidence block to the visible and persisted final answer, so a model cannot silently override the computed decision. No database schema change is required.

## Acceptance and interpretation

A code change is not accepted merely because it compiles. Required gates:
- Core unit tests pass.
- Existing Qwen contract and evidence tests remain present and are not weakened.
- Real Qwen source-extraction tests pass.
- Android validation passes.
- The resulting project path remains scoped and does not change SQLite schema.
- Physical-device inference remains a separate later acceptance gate.

A failing Qwen extraction test is evidence of a model limitation. It must not be hidden by weakening the deterministic validator.
