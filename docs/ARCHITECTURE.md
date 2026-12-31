# Tesltec — Android Architecture

## Product boundary
Tesltec is an independent Android-first, Persian-first personal AI assistant. Local inference is the default path; cloud providers are optional adapters. Project memory and document knowledge remain owned by Tesltec.

## Implemented module boundaries
1. **Presentation / app:** Jetpack Compose UI, MainActivity composition root, provider selection, conversation flow and current orchestration entry point.
2. **App services / persistence:** SQLiteOpenHelper stores for conversations, documents, project memory, assistant runs, tasks, tool audit and assistant profiles; Android Keystore-backed encryption for protected payloads and credentials.
3. **Knowledge:** document importers (TXT/Markdown, PDF with Persian/English OCR, DOCX, XLSX), chunking, hybrid/lexical ranking, project-scoped context and untrusted-evidence envelopes.
4. **Core:** provider-neutral ModelProvider, HTTP provider adapters, coordinator/parser contracts, knowledge algorithms, approval policy, MCP HTTP and connector protocols.
5. **Tools:** typed tool descriptors, ToolRegistry, approval gate, audit lifecycle and project-bound adapters.
6. **Runtime:** local Qwen/llama.cpp JNI, E5 embeddings, ARM64 PRoot/Alpine preparation and Pi bridge protocol foundations.

## Runtime and provider principles
- Local Qwen is the first-choice runtime for ordinary chat; no API key is required for local inference.
- OpenAI, Anthropic, Gemini and OpenAI-compatible adapters remain optional.
- Providers must be replaceable without changing memory, document, conversation or project formats.
- The current ModelProvider response contract is text-oriented. Native structured tool-call blocks and common provider capability negotiation remain planned.
- The current multi-assistant orchestration is initiated from MainActivity; AssistantCoordinator plans/records/handoffs but does not itself call models or execute tools.

## Persistence and migration
Persistence currently uses Android SQLiteOpenHelper, not Room. Database DDL and migrations live in Kotlin store classes. The 2026-12-31 baseline audit lists all seven databases, their versions and upgrade paths. A schema change requires an explicit migration and upgrade test; encrypted payload changes must preserve authenticated associated data and existing records.

## Trust boundaries
- Imported documents, retrieved memory, MCP metadata and model output are untrusted.
- Model-produced tool requests are proposals only. ToolRegistry and the user approval gate remain the execution authority.
- Conflicting or incomplete evidence must not be collapsed into a single asserted fact.
- Sensitive project memory and documents remain project-scoped and encrypted at rest.

## Aether reuse and licensing
Aether is an upstream reference, not the identity or ownership boundary of Tesltec. Reused components must retain exact provenance, license and notices. Preserve GPL-3.0 obligations and THIRD_PARTY_NOTICES.md.

## Deferred / acceptance gates
- Physical-device local inference and PRoot/Alpine acceptance on POCO M4 Pro.
- Operational Pi Bridge transport until physical ARM64 runtime acceptance.
- Full independent Workflow Engine and complete MCP/tool-loop integration.
- Adaptive multi-page UI and final accessibility review.
- Release APK until all acceptance gates pass and signing certificate matches the installed baseline.
