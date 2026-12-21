# Aether Extraction Register

This register distinguishes source adapted into Tesltec from upstream code fetched only during CI asset provisioning. It must be updated whenever another upstream file or dependency is adopted.

Pinned upstream: Aether commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9`, GPL-3.0.

| Area | Tesltec status | Upstream relationship | Required controls / remaining work |
|---|---|---|---|
| Pi JSONL protocol | Adapted in Tesltec core | Protocol concepts and selected implementation adapted into Tesltec-owned Kotlin contracts | Preserve attribution/license obligations; maintain parser tests, malformed-frame behavior and bounded input |
| Alpine ARM64 runtime assets | Downloaded and verified during CI; not hand-copied into source tree | PRoot, loader, libtalloc and RootFS fetched by immutable commit and Git blob SHA | Keep SHA verification, device compatibility tests, SBOM/license review and GPL compliance |
| Pi Bridge bundle | Built during CI from pinned upstream source | Selected Pi Bridge package files are fetched, npm dependencies installed from pinned lockfile, then bundle generated | Missing upstream test file must be added to provisioning; assert non-zero tests; inventory full dependency licenses; do not activate before Runtime acceptance |
| Pi agent runner | Not yet integrated | Candidate for selective adaptation only | Review exact source, APIs, lifecycle and security boundary before adoption |
| Shared chat client | Not yet integrated as a direct upstream module | Candidate for selective adaptation | Compare with Tesltec provider abstraction; avoid duplicate provider stacks and credential leaks |
| Runtime contracts | Tesltec-owned Android host exists | Upstream runtime behavior used as reference | Keep Android targetSdk 35 and nativeLibraryDir execution strategy; physical-device acceptance required |
| Chat history | Tesltec-owned encrypted conversation store exists | No wholesale Aether history module imported | Preserve encryption, project isolation and explicit migration tests |
| Tool executor | Tesltec permission-aware contracts/broker foundation | Selective adaptation may be evaluated later | Threat model, per-tool permission, visible approval and audit trail required |
| Phone use policy | Tesltec narrow broker foundation | Reference only; no broad automation imported | No Accessibility, shell, root or background control without separate consent and review |
| MCP manager | Tesltec guarded JSON-RPC HTTP client exists | No unverified wholesale MCP manager import | Add session/SSE, setup UX and visible approval only after tests |

## Adaptation standard

For every future adopted component, record: exact upstream path and commit, license, dependencies, Tesltec-owned files, modifications/improvements, security implications, tests and acceptance criteria. Copying code without adapting it to Tesltec's architecture and Android constraints is not the project goal.
