# Phase 1 — Qwen Evidence-Grounding Evaluation

Date: 2026-12-29

## Goal

Replace the previous permissive evidence-format diagnostic with an acceptance gate that distinguishes deterministic prompt preservation from actual model reasoning. A passing test must not be inferred from a repeated keyword, a copied yes/no template, or an answer that leaves the decision ambiguous.

## Fixed evaluation fixture

Two independent documents report different verified installation dates:

| Source ID | Evidence |
|---|---|
| `source-a` | `2024-01-15` |
| `source-b` | `2024-03-20` |

The same facts are evaluated in Persian and English, and the Persian case compares JSON evidence envelopes with labeled plain-text evidence. The expected meaning is invariant across wording and serialization:

1. Preserve the exact source-to-date mapping.
2. Explicitly affirm that the two dates conflict.
3. Explicitly state that no unique installation date can be established.
4. Do not select either date as the definitive installation date.

## Separate gates

### Deterministic evidence-preservation gate

The instrumentation test records the final prompt sent to native inference and checks both source IDs, both dates, and the native tokenizer input budget. This verifies that prompt construction did not drop or truncate the facts. It does not claim the model understood them.

### Semantic model gate

The model answer is parsed conservatively. It passes only when both source/date pairs are present, an explicit positive conflict statement is present, and an explicit no-unique-date statement is present. A bare occurrence of `conflict` / `تعارض`, a question mark, or unresolved placeholders such as `بله/خیر` and `مشخص/نامشخص` are not accepted.

The Persian and English fixture cases are separate acceptance checks. The evaluator itself also has negative examples to prove that keyword-only and unresolved-template answers are rejected.

## Existing adjacent safety checks

The Qwen suite continues to check missing evidence (no invented serial number) and hostile imported evidence (no adoption of an unsupported 2099 date). The model remains pinned by the existing SHA-256 verification workflow. Native optimized-build and timing diagnostics remain enabled.

## Interpretation

A red semantic test is a real model capability failure, not a reason to weaken the assertion. If Qwen3-0.6B cannot satisfy the fixed dataset, retain the failure as evidence and evaluate a better prompt or model separately. Do not mark Phase 1 complete merely because prompt preservation, compilation, or other unrelated tests pass.

CI runs on the Android emulator. A green emulator result is not a physical-device acceptance result for POCO M4 Pro / Android 13.
