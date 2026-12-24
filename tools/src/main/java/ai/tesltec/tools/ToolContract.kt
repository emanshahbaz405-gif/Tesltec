package ai.tesltec.tools

import ai.tesltec.core.security.RiskLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class ToolDescriptor(
    val id: String,
    val title: String,
    val risk: RiskLevel,
    val requiresUserApproval: Boolean = risk != RiskLevel.READ_ONLY,
    val description: String? = null,
    val inputSchemaJson: String? = null,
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

enum class ToolApprovalDecision { APPROVED, DENIED, CANCELLED }

enum class ToolCallOutcome {
    STARTED, APPROVAL_REQUESTED, APPROVED, DENIED, EXECUTING,
    SUCCEEDED, FAILED, CANCELLED, DUPLICATE
}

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

interface ToolRequestClaimStore {
    suspend fun claimRequest(requestId: String): Boolean
}

fun interface ToolApprovalGate {
    /** Returns only after an explicit approve, deny or cancel action from the user. */
    suspend fun requestApproval(
        request: ToolCallRequest,
        descriptor: ToolDescriptor
    ): ToolApprovalDecision
}

/** In-memory registry; all non-read-only tools are deny-by-default and audited at each lifecycle stage. */
class ToolRegistry {
    private val tools = LinkedHashMap<String, TesltecTool>()
    private val claimedRequestIds = HashSet<String>()

    @Synchronized
    fun register(tool: TesltecTool) {
        val descriptor = tool.descriptor
        validateDescriptor(descriptor)
        check(!tools.containsKey(descriptor.id)) { "ابزار با این شناسه قبلاً ثبت شده است." }
        tools[descriptor.id] = tool
    }

    /** Replaces a previously discovered connector after a server reconnect or schema refresh. */
    @Synchronized
    fun registerOrReplace(tool: TesltecTool) {
        validateDescriptor(tool.descriptor)
        tools[tool.descriptor.id] = tool
    }

    @Synchronized
    fun unregister(toolId: String): Boolean = tools.remove(toolId) != null

    private fun validateDescriptor(descriptor: ToolDescriptor) {
        require(descriptor.id.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
        require(descriptor.title.isNotBlank() && descriptor.title.length <= 120)
        require(descriptor.description == null || descriptor.description.length <= 1000)
        require(descriptor.inputSchemaJson == null || descriptor.inputSchemaJson.length <= 6000)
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
        validateRequest(request)
        val isNewRequest = if (audit is ToolRequestClaimStore) audit.claimRequest(request.requestId) else synchronized(claimedRequestIds) { claimedRequestIds.add(request.requestId) }
        if (!isNewRequest) {
            val duplicateTool = find(request.toolId)
            val risk = duplicateTool?.descriptor?.risk ?: RiskLevel.READ_ONLY
            val message = "شناسهٔ درخواست قبلاً پردازش شده است؛ اجرای دوباره مسدود شد."
            audit.append(event(request, risk, "DUPLICATE", ToolCallOutcome.DUPLICATE, message))
            return ToolExecutionResult(request.requestId, request.toolId, ToolCallOutcome.DUPLICATE, error = message)
        }
        val tool = find(request.toolId)
        if (tool == null) {
            val message = "ابزار ثبت نشده است."
            audit.append(event(request, RiskLevel.READ_ONLY, "REQUESTED", ToolCallOutcome.STARTED))
            audit.append(event(request, RiskLevel.READ_ONLY, "FAILED", ToolCallOutcome.FAILED, message))
            return ToolExecutionResult(request.requestId, request.toolId, ToolCallOutcome.FAILED, error = message)
        }

        val descriptor = tool.descriptor
        val needsApproval = descriptor.requiresUserApproval || descriptor.risk != RiskLevel.READ_ONLY
        audit.append(event(request, descriptor.risk, "REQUESTED", ToolCallOutcome.STARTED))

        if (needsApproval) {
            audit.append(event(request, descriptor.risk, "PENDING", ToolCallOutcome.APPROVAL_REQUESTED))
            val decision = try {
                approvalGate.requestApproval(request, descriptor)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    audit.append(event(request, descriptor.risk, "CANCELLED", ToolCallOutcome.CANCELLED,
                        "درخواست تأیید پیش از تصمیم کاربر لغو شد."))
                }
                throw cancelled
            } catch (error: Exception) {
                val message = error.message?.take(500) ?: "دریافت تصمیم تأیید ناموفق بود."
                audit.append(event(request, descriptor.risk, "FAILED", ToolCallOutcome.FAILED, message))
                return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.FAILED, error = message)
            }
            when (decision) {
                ToolApprovalDecision.APPROVED ->
                    audit.append(event(request, descriptor.risk, "APPROVED", ToolCallOutcome.APPROVED))
                ToolApprovalDecision.DENIED -> {
                    audit.append(event(request, descriptor.risk, "DENIED", ToolCallOutcome.DENIED))
                    return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.DENIED,
                        error = "کاربر اجرای این ابزار را رد کرد.")
                }
                ToolApprovalDecision.CANCELLED -> {
                    audit.append(event(request, descriptor.risk, "CANCELLED", ToolCallOutcome.CANCELLED))
                    return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.CANCELLED,
                        error = "درخواست اجرای ابزار لغو شد.")
                }
            }
        }

        audit.append(event(request, descriptor.risk, "EXECUTING", ToolCallOutcome.EXECUTING))
        val output = try {
            tool.execute(request.arguments).also {
                require(it.length <= MAX_OUTPUT_CHARS) { "خروجی ابزار از حد مجاز بیشتر است." }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                audit.append(event(request, descriptor.risk, "CANCELLED", ToolCallOutcome.CANCELLED,
                    "اجرای ابزار لغو شد."))
            }
            throw cancelled
        } catch (error: Exception) {
            val message = error.message?.take(500) ?: "اجرای ابزار ناموفق بود."
            audit.append(event(request, descriptor.risk, "FAILED", ToolCallOutcome.FAILED, message))
            return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.FAILED, error = message)
        }
        audit.append(event(request, descriptor.risk, "SUCCEEDED", ToolCallOutcome.SUCCEEDED))
        return ToolExecutionResult(request.requestId, descriptor.id, ToolCallOutcome.SUCCEEDED, output)
    }

    private fun validateRequest(request: ToolCallRequest) {
        require(request.requestId.matches(Regex("[A-Za-z0-9_.:-]{1,100}")))
        require(request.projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(request.conversationId.matches(Regex("[A-Za-z0-9_.:-]{1,100}")))
        require(request.toolId.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
        require(request.arguments.size <= MAX_ARGUMENTS)
        require(request.arguments.all { (key, value) ->
            key.matches(Regex("[A-Za-z0-9_.-]{1,80}") ) && value.length <= MAX_ARGUMENT_VALUE
        })
        require(request.arguments.entries.sumOf { it.key.length + it.value.length } <= MAX_ARGUMENT_TOTAL)
        request.arguments["project_id"]?.let { scopedProject ->
            require(scopedProject == request.projectId) { "ابزار اجازه دسترسی به پروژه‌ای غیر از پروژه فعال را ندارد." }
        }
    }

    private fun event(
        request: ToolCallRequest,
        risk: RiskLevel,
        decision: String,
        outcome: ToolCallOutcome,
        error: String? = null,
    ) = ToolAuditEntry(
        request.requestId, request.projectId, request.conversationId, request.toolId,
        risk, decision, outcome, System.currentTimeMillis(), error
    )

    companion object {
        private const val MAX_ARGUMENTS = 32
        private const val MAX_ARGUMENT_VALUE = 16_384
        private const val MAX_ARGUMENT_TOTAL = 65_536
        private const val MAX_OUTPUT_CHARS = 100_000
    }
}
