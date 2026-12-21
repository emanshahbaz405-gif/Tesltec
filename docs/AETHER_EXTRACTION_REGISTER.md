# Aether Extraction Register

| Area | Candidate | Initial decision | Required before copying |
|---|---|---|---|
| Pi agent runner | `PiAgentRunner.kt` | Evaluate for direct adaptation | Full file review, license header, dependent APIs |
| Kotlin/Node bridge | `PiKernelBridge.kt`, `PiBridgeProtocol.kt` | Reuse protocol concepts; defer runtime | Full protocol review and dependency map |
| Shared chat client | `SharedPiChatClient.kt` | Candidate for selective adaptation | Provider/license review and decoupling |
| Runtime contracts | `RuntimeContracts.kt` | Candidate | Review all implementations and platform assumptions |
| Chat history | `ChatHistory*` | Candidate data model | Schema/migration and dependency review |
| Tool executor | `AetherToolExecutor.kt` | Adapt selectively | Review runtime router and all called tools |
| Phone use policy | `PhoneUsePolicy.kt` | Reference only initially | Threat model and Android permission UX |
| MCP manager | Shared MCP implementation | Not yet verified | Locate exact source path and inspect implementation |
| Alpine/Termux | Runtime packages | Defer | Device compatibility, licensing, attack surface |

No Aether source files have been copied into this scaffold yet. This register is a plan, not a claim of completed extraction.
