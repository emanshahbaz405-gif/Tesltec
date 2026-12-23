package ai.tesltec.tools

import ai.tesltec.core.security.RiskLevel

data class ToolDescriptor(
    val id: String,
    val title: String,
    val risk: RiskLevel,
    val requiresUserApproval: Boolean = risk != RiskLevel.READ_ONLY,
)

interface TesltecTool {
    val descriptor: ToolDescriptor
    suspend fun execute(arguments: Map<String, String>): String
}

data class ToolCallRequest(
    val requestId: String,
    val projectId: String,
    val conversationId: String,
    val toolId: String,
    val arguments: Map<String, String>,
)

enum class ToolCallOutcome { STARTED, SUCCEEDED, FAILED, DENIED }

data class ToolExecutionResult(
    val requestId: String,
    val toolId: String,
    val outcome: ToolCallOutcome,
    val output: String? = null,
    val error: String? = null,
)

data class ToolAuditEntry(
    val requestId: String,
    val projectId: String,
    val conversationId: String,
    val toolId: String,
    val risk: RiskLevel,
    val decision: String,
    val outcome: ToolCallOutcome,
    val occurredAt: Long,
    val error: String? = null,
)

fun interface ToolAuditSink {
    suspend fun append(entry: ToolAuditEntry)
}

fun interface ToolApprovalGate {
    /** Implementations must show the exact tool/action and wait for an explicit user decision. */
    suspend fun requestApproval(request: ToolCallRequest, descriptor: ToolDescriptor): Boolean
}

/** In-memory registry; write-capable tools are deny-by-default until the UI approval gate returns true. */
class ToolRegistry {
    private val tools = LinkedHashMap<String, TesltecTool>()

    @Synchronized
    fun register(tool: TesltecTool) {
        val descriptor = tool.descriptor
        require(descriptor.id.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
        require(descriptor.title.isNotBlank() && descriptor.title.length <= 120)
        check(!tools.containsKey(descriptor.id)) { "ابزار با این شناسه قبلاً ثبت شده است." }
        tools[descriptor.id] = tool
    }

    @Synchronized
    fun list(): List<ToolDescriptor> = tools.values.map { it.descriptor }

    @Synchronized
    fun find(toolId: String): TesltecTool? = tools[toolId]

    suspend fun execute(
        request: ToolCallRequest,
        approvalGate: ToolApprovalGate,
        audit: ToolAuditSink,
    ): ToolExecutionResult {
        require(request.requestId.matches(Regex("[A-Za-z0-9_.:-]{1,100}")))
        require(request.projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(request.conversationId.matches(Regex("[A-Za-z0-9_.:-]{1,100}")))
        require(request.arguments.size <= MAX_ARGUMENTS)
        require(request.arguments.all { (key, value) ->
            key.matches(Regex("[A-Za-z0-9_.-]{1,80}")) && value.length <= MAX_ARGUMENT_VALUE
        })
        require(request.arguments.entries.sumOf { it.key.length + it.value.length } <= MAX_ARGUMENT_TOTAL)

        val tool = find(request.toolId) ?: return ToolExecutionResult(
            request.requestId, request.toolId, ToolCallOutcome.FAILED, error = "ابزار ثبت نشده است."
        )
        val descriptor = tool.descriptor
        val needsApproval = descriptor.requiresUserApproval || descriptor.risk != RiskLevel.READ_ONLY
        val approved = if (needsApproval) approvalGate.requestApproval(request, descriptor) else true
        if (!approved) {
            audit.append(ToolAuditEntry(
                request.requestId, request.projectId, request.conversationId, descriptor.id,
                descriptor.risk, "DENIED", ToolCallOutcome.DENIED, System.currentTimeMillis()
            ))
            return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.DENIED,
                error = "کاربر اجرای این ابزار را تأیید نکرد.")
        }

        audit.append(ToolAuditEntry(
            request.requestId, request.projectId, request.conversationId, descriptor.id,
            descriptor.risk, if (needsApproval) "APPROVED" else "READ_ONLY",
            ToolCallOutcome.STARTED, System.currentTimeMillis()
        ))
        return try {
            val output = tool.execute(request.arguments)
            require(output.length <= MAX_OUTPUT_CHARS) { "خروجی ابزار از حد مجاز بیشتر است." }
            audit.append(ToolAuditEntry(
                request.requestId, request.projectId, request.conversationId, descriptor.id,
                descriptor.risk, if (needsApproval) "APPROVED" else "READ_ONLY",
                ToolCallOutcome.SUCCEEDED, System.currentTimeMillis()
            ))
            ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.SUCCEEDED, output)
        } catch (error: Exception) {
            audit.append(ToolAuditEntry(
                request.requestId, request.projectId, request.conversationId, descriptor.id,
                descriptor.risk, if (needsApproval) "APPROVED" else "READ_ONLY",
                ToolCallOutcome.FAILED, System.currentTimeMillis(),
                error.message?.take(500) ?: "اجرای ابزار ناموفق بود."
            ))
            ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.FAILED,
                error = error.message?.take(500) ?: "اجرای ابزار ناموفق بود.")
        }
    }

    companion object {
        private const val MAX_ARGUMENTS = 32
        private const val MAX_ARGUMENT_VALUE = 16_384
        private const val MAX_ARGUMENT_TOTAL = 65_536
        private const val MAX_OUTPUT_CHARS = 100_000
    }
}
