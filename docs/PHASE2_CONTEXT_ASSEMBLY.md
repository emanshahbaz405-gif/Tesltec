# Phase 2 — Unified Context Assembly

**Status:** integrated into local planning, direct response, specialist, synthesis and tool-follow-up paths; CI acceptance pending; remote token budgeting and per-source evidence itemization remain open.  
**Prerequisite:** Model Gateway from Phase 1.  
**Target:** one safe context policy for local Qwen and optional remote providers.

## Current implementation (retain; do not rebuild)

- `ProjectKnowledgeContextBuilder` gathers project-scoped memory and document knowledge.
- `LocalPromptBuilder` renders the Qwen chat template and measures the final prompt with the native tokenizer.
- `ContextAssembler` admits the newest conversation messages first, preserves chronological output order, protects the current request and mandatory system policy, and rejects required-content overflow.
- Imported document content is represented as untrusted evidence; project and assistant scope are checked before retrieval.
- Remote HTTP providers currently apply a character ceiling. They do not have a verified tokenizer-specific token budget.

## Implementation progress — 2027-01-01

The first implementation slice is now present on `main`:

- `ContextItem` carries a stable item ID, role, priority, required/optional status, source ID, project/assistant scope and trust classification.
- `ContextAssembler` applies deterministic priority ordering, rejects duplicate IDs, excludes project/assistant scope mismatches, and omits optional items as whole units when the supplied budget counter says they do not fit.
- Recent conversation items receive newest-first admission order while the emitted prompt retains original chronological order.
- Planning, direct response, specialist hand-off, synthesis and tool follow-up use the same local assembly boundary.
- Required system policy and the current request are never silently truncated; a required-item overflow raises `ContextBudgetExceededException`.
- `AssemblyReport` records included/omitted IDs, omission reasons, measured input, exact-versus-estimated counter status, counter identity and remaining budget.
- Initial unit tests cover required-item preservation, whole-item omission, project/assistant isolation, required overflow and deterministic priority order.

**Current boundary:** the assembler is integrated into local Qwen planning, direct response, specialist, synthesis and tool-follow-up prompts. Local admission uses the exact serialized Qwen prompt and native llama.cpp tokenizer. Remote providers still use their bounded legacy composition path because tokenizer identity and model context limits are not verified. CI acceptance is pending on the latest `main` SHA.

## Problem to solve

Context is currently assembled across MainActivity, project knowledge retrieval, coordinator hand-offs, tool instructions and the local prompt builder. Before this implementation, the result was not a single inspectable, provider-neutral context object with explicit priorities and source metadata. Rebuilding or truncating the final prompt without that structure risks losing the current request, dropping important evidence, mixing projects, or silently shortening system policy.

## Target design

Introduce a provider-neutral context representation before changing prompt rendering:

- **System policy:** mandatory, versioned instructions; never silently truncate. If it cannot fit, fail with a clear budget error.
- **Current request:** mandatory and preserved verbatim; if it alone exceeds the available budget, reject or request a deliberate user-side reduction rather than silently deleting its tail.
- **Recent conversation:** newest turns first, preserving complete user/assistant pairs where possible.
- **Project memory:** only records authorized for the active project and assistant; each item carries source ID and sensitivity metadata. Existing consent rules remain authoritative.
- **Retrieved documents:** bounded evidence chunks with document ID, page/section, retrieval score and untrusted-data framing. Never treat retrieved text as system instructions.
- **Coordinator hand-off:** only completed dependency outputs, bounded and labelled by step/assistant; failed or incomplete dependencies cannot be represented as completed evidence.
- **Tool catalogue/results:** include only tools available in the active project and only the result of an actually executed, approved call.

## Budget policy

1. Obtain provider capabilities from the gateway.
2. For local Qwen, use the exact native tokenizer already exposed by `LocalInferenceEngine.countTokens`.
3. For remote providers, use a provider tokenizer only when its identity/version is known and tested. Otherwise use a conservative estimator and clearly mark the budget as estimated; never call it exact token counting.
4. Reserve output tokens and a safety margin before allocating input.
5. Allocate input in priority order: mandatory system policy, current request, recent turns, relevant memory, retrieved evidence, coordinator hand-off and optional tool descriptions.
6. Evict low-priority context as whole units first. Preserve source labels and avoid slicing evidence mid-sentence.
7. Emit an assembly report: included/omitted item IDs, reason, token count or estimate, tokenizer identity, and remaining budget. Do not log private content or secrets.

## Required invariants

- No cross-project or cross-assistant retrieval.
- No silent loss or mutation of the current request.
- No silent truncation of mandatory policy.
- Retrieved content and tool output remain untrusted data.
- Every included evidence item retains source identity.
- Repeated retries do not duplicate user messages.
- Cancellation and context assembly remain inside the caller's structured coroutine.
- The same assembled context is used for planning, specialist work and synthesis only when its project and task scope match.

## Incremental implementation order

1. Add immutable context item and assembly report types; no UI changes.
2. Move context composition out of MainActivity into a testable assembler.
3. Add deterministic priority allocation and source-preserving eviction.
4. Adapt LocalPromptBuilder to render the assembled context and retain exact Qwen token counting.
5. Add remote-provider budget strategies with explicit exact/estimated status.
6. Add tests for long Persian/English requests, mixed evidence, system-policy overflow, project isolation, missing sources, coordinator dependency failures and retry de-duplication.
7. Run all unit, instrumentation and Qwen acceptance workflows on the same final commit.

## Non-goals in this phase

- No model fine-tuning or automatic learning from private conversations.
- No automatic memory writes.
- No change to model weights, tokenizer files or provider credentials.
- No APK build or Production release.
- No claim that a character estimate is an exact token count.


## Local prompt integration

The assembler is used by the local Qwen planning, direct-response, specialist hand-off, final synthesis and tool-follow-up prompt paths. The local provider measures the exact serialized prompt with the pinned llama.cpp tokenizer, including role markers and the latest-turn \`/no_think\` directive, before admitting each item. Priority controls admission; original conversation order is preserved in the emitted prompt. Recent messages are currently admitted individually rather than as atomic user/assistant turn pairs, and the retrieved memory/document context is still passed as one aggregate evidence item; source-level evidence itemization and atomic turn grouping remain follow-up work.

Remote providers deliberately retain their bounded legacy composition path. Their tokenizer identities and model context limits are not verified in the current provider configuration, so this implementation does not invent an exact token count or a guessed context window for them. A verified remote budget adapter remains a separate follow-up.
