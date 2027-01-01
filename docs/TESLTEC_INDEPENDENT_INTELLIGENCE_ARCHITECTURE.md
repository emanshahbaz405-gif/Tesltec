# Tesltec Independent Intelligence Architecture

**Status:** architecture baseline established; no from-scratch foundation-model training is in scope.
**Repository:** emanshahbaz405-gif/Tesltec
**Branch:** main
**Primary target:** Android / POCO M4 Pro (Android 13, ARM64)
**Design objective:** build an independent, offline-capable assistant system whose memory, project knowledge, orchestration, policies and tools belong to Tesltec and are not tied to one model vendor.

## 1. Core decision

Tesltec will reuse a licensed, pretrained language model as an interchangeable inference engine. It will not attempt to reproduce Qwen's pretraining, tokenizer training, large-scale data curation, distributed training stack or foundation-model research.

"Independent intelligence" means Tesltec owns the application-level intelligence system: project isolation, durable memory, retrieval, planning, tool selection, approvals, audit, recovery, evaluation and user experience. It does not mean that the first release has independently pretrained foundation-model weights. Any later Tesltec-tuned weights are a separate, evidence-driven milestone.

## 2. What to reuse from Qwen and the ecosystem

| Capability | Reuse decision | Conditions |
|---|---|---|
| Qwen3 pretrained weights | Reuse the pinned Qwen3-0.6B GGUF as the first local engine | Preserve Apache-2.0 attribution and verify the exact artifact hash |
| Qwen tokenizer and chat format | Reuse the format paired with the selected model | Keep tokenizer/template version aligned with model metadata |
| Transformer architecture | Learn from published Qwen technical material; do not reimplement the architecture for the first product | Treat published architecture as reference, not a license to copy unrelated code |
| llama.cpp | Reuse the pinned native inference runtime and JNI integration | Pin source revision, build flags and notices; measure device behavior |
| Quantization | Reuse the published Q4_0 artifact initially | Benchmark quality, RAM and speed before changing quantization |
| Training methods | Reuse established SFT and parameter-efficient fine-tuning methods only if evaluation shows a repeatable gap | Train outside the phone; retain dataset provenance and model lineage |
| General language knowledge | Keep in pretrained weights | Do not duplicate general knowledge into project memory |
| Project facts and documents | Use Tesltec's encrypted memory and document retrieval | Keep project boundaries, source identity and approval controls |

Initial model artifact:
- Repository: ggml-org/Qwen3-0.6B-GGUF
- File: Qwen3-0.6B-Q4_0.gguf
- Expected SHA-256: da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4
- Expected size: approximately 429 MB
- Model license recorded by the project: Apache-2.0

## 3. Tesltec-owned layers

### A. Model adapter boundary
Keep the provider-neutral ModelProvider contract. The local Qwen runtime is the default backend. HTTP providers remain opt-in compatibility choices, never a prerequisite for ordinary chat. Future model engines must be replaceable without changing memory or conversation formats.

### B. Coordinator and reasoning workflow
The current coordinator is deterministic and keyword/domain based. Preserve it as a safe baseline, but do not describe it as autonomous reasoning. Evolve it in stages:
1. structured request classification;
2. explicit plan representation with dependencies and completion criteria;
3. model-assisted planning constrained to a validated schema;
4. execution only through registered tools and permission policy;
5. result verification and synthesis with uncertainty preserved.

The model may propose a plan or tool call; it must not grant itself permissions. Destructive or external side effects remain approval-gated and audited.

### C. Project memory
Keep encrypted, project-scoped memory as Tesltec-owned data. A memory proposal is not a model-weight update. User confirmation remains required before durable memory writes. Sensitive memory must not be injected into model prompts unless a separately reviewed policy explicitly permits it.

### D. Project knowledge and documents
Use retrieval-augmented generation (RAG) for PDFs, text, DOCX, XLSX and OCR output. Retrieved content is untrusted reference data, not executable instruction. Preserve document source, project scope and retrieval limits. Do not fine-tune on every uploaded file.

### E. Tools and audit
Keep typed tool contracts, least privilege, approval gates, idempotency claims and append-only audit. Tool output is untrusted data. Network connectors are optional integrations and are not required for local inference or local document Q&A.

## 4. Learning and specialization strategy

Use the least expensive technique that closes a measured quality gap:

1. **Prompt and policy improvements:** first choice for instruction-following and output-format issues.
2. **Curated retrieval:** first choice for changing facts, company/project knowledge and technical references.
3. **Approved examples and evaluation sets:** collect representative Persian and English tasks with expected properties and source references.
4. **LoRA/QLoRA supervised fine-tuning:** consider only when repeated failures cannot be solved by prompt or retrieval. Run training on suitable workstation/cloud hardware, not on the target phone.
5. **Distillation or a larger base model:** consider only after measuring quality, licensing, latency, RAM and deployment size.
6. **Pretraining from scratch:** explicitly out of scope unless Tesltec later has a research team, lawful large-scale corpus, substantial compute budget and a compelling reason that cannot be met by adaptation.

No automatic training on private conversations or project documents. Training data requires explicit selection, redaction, provenance, permission and evaluation.

## 5. Device and offline policy

- Normal inference must run locally after the model artifact is downloaded and verified.
- First model download requires connectivity; this is a one-time provisioning step unless the user replaces the model.
- Local inference, project memory and locally imported documents must not require an API key or external server.
- Cloud providers and remote connectors are explicit optional modes.
- The initial 0.6B model is a constrained mobile baseline, not a claim of Qwen-level reasoning quality. Persian reasoning quality must be measured on-device.
- Do not assume GPU acceleration. Record actual token throughput, peak memory, thermal behavior and battery impact on the POCO M4 Pro.

## 6. Audit findings from the current codebase

Implemented foundations:
- provider-neutral ModelProvider abstraction and HTTP adapters;
- local llama.cpp/JNI provider and pinned Qwen3 GGUF downloader with SHA-256 verification;
- encrypted project memory and project-scoped document retrieval;
- local Persian/English OCR and document import paths;
- deterministic assistant coordinator and persisted assistant-run history;
- typed tool registry, approval gate, duplicate-request claims and audit trail.

Gaps that remain:
- the app previously defaulted to cloud mode; this change makes local mode the default for fresh installs while preserving an explicitly saved user choice;
- local inference has not yet been accepted on the physical POCO M4 Pro;
- the local provider currently uses the generic non-streaming fallback: native JNI exposes blocking generation rather than token callbacks;
- local Qwen prompt construction already uses exact native token counting, but context composition is still spread across UI, knowledge retrieval, coordinator hand-offs and prompt rendering;
- remote HTTP providers enforce a character ceiling, not a verified tokenizer-specific budget; a provider-neutral context assembler and explicit exact-versus-estimated budget strategy remain to be implemented;
- coordinator planning is keyword-based rather than model-assisted structured planning;
- memory extraction is rule-based and approval-driven; it is not online learning or weight training;
- model/tool behavior needs explicit Persian and English offline evaluation.

## 7. Acceptance gates

A milestone is accepted only with evidence for each applicable gate:

1. **Local-first selection:** a fresh install selects local mode and does not ask for an API key.
2. **Provisioning:** download, SHA-256 verification, interrupted-download cleanup and model replacement work.
3. **Offline inference:** airplane-mode Persian and English conversations succeed after provisioning; no cloud request is made.
4. **Context safety:** token-aware prompt budgeting prevents context overflow and preserves the most relevant system, recent-history and retrieved context.
5. **Runtime stability:** cancellation, background/resume, low-memory behavior and resource release are tested on the physical device.
6. **Memory isolation:** cross-project and cross-assistant retrieval tests pass; user approval controls persistent writes.
7. **Coordinator safety:** structured plans validate; failed dependencies block downstream work; tool approval and audit cannot be bypassed.
8. **Replaceability:** a second local backend can be selected without migrating memory, documents or conversations.
9. **Quality:** a versioned Persian/English test set reports accuracy, unsupported-claim rate, tool-call correctness and latency for each candidate model.

## 8. Implementation order

1. Establish this architecture baseline and keep local inference as the default.
2. Complete local model provisioning and physical-device offline inference acceptance.
3. Complete the provider-selection gateway and preserve explicit local-versus-remote routing; do not silently fall back from local to cloud.
4. Unify context assembly across project knowledge, conversation history, coordinator hand-offs and tools; retain exact local token counting and label remote estimates honestly.
5. Add reliable token-level local streaming only after the JNI/native API exposes incremental generation and cancellation safely.
6. Strengthen project retrieval and memory ranking without conflating retrieval with model training.
7. Upgrade the coordinator to constrained structured planning and verified tool execution.
8. Build a Persian/English evaluation corpus from approved examples, then benchmark candidate models before considering LoRA/QLoRA.
9. Keep HTTP providers and external connectors optional; never make them a dependency of core chat.

## 9. License and provenance controls

Maintain a per-component inventory of model, weights, tokenizer, runtime, native dependencies, training datasets and derived artifacts. Preserve upstream license files and attribution. The currently documented Qwen3 GGUF artifact is Apache-2.0; llama.cpp and each native dependency must retain their own notices. Aether-derived components are separately recorded under GPL-3.0 and must not be mixed into the Qwen license assessment.
