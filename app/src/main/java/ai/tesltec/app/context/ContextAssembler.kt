package ai.tesltec.app.context

import ai.tesltec.core.model.ModelMessage

/** Importance order is explicit and stable; lower ordinal values are retained first. */
enum class ContextPriority {
    SYSTEM_POLICY,
    CURRENT_REQUEST,
    RECENT_CONVERSATION,
    PROJECT_MEMORY,
    RETRIEVED_EVIDENCE,
    COORDINATOR_HANDOFF,
    TOOL_CONTEXT
}

enum class ContextTrust { TRUSTED_POLICY, USER_INPUT, UNTRUSTED_DATA }
enum class TokenCountKind { EXACT, ESTIMATE }

data class ContextItem(
    val id: String,
    val role: String,
    val content: String,
    val priority: ContextPriority,
    val required: Boolean,
    val sourceId: String? = null,
    val projectId: String? = null,
    val assistantId: String? = null,
    val retentionOrder: Int = 0,
    val trust: ContextTrust = ContextTrust.UNTRUSTED_DATA,
    /** Multiple role-preserving messages admitted or omitted as one atomic context item. */
    val messages: List<ModelMessage>? = null
) {
    init {
        require(id.isNotBlank()) { "Context item id must not be blank." }
        require(role in setOf("system", "user", "assistant")) { "Unsupported context role." }
        require(content.isNotEmpty()) { "Context item content must not be empty." }
        require(messages == null || messages.isNotEmpty()) { "Grouped context messages must not be empty." }
        require(messages == null || messages.all { it.role in setOf("system", "user", "assistant") && it.content.isNotEmpty() }) {
            "Grouped context messages must have supported roles and non-empty content."
        }
        if (priority == ContextPriority.SYSTEM_POLICY) {
            require(role == "system" && required && trust == ContextTrust.TRUSTED_POLICY)
        }
        if (priority == ContextPriority.CURRENT_REQUEST) {
            require(role == "user" && required)
        }
    }
}

data class AssemblyReport(
    val includedItemIds: List<String>,
    val omittedItemIds: List<String>,
    val omissionReasons: Map<String, String>,
    val measuredInputTokens: Int,
    val tokenCountKind: TokenCountKind,
    val tokenizerIdentity: String,
    val inputBudget: Int,
    val remainingBudget: Int
)

data class ContextAssemblyResult(
    val messages: List<ModelMessage>,
    val report: AssemblyReport
)

/**
 * Deterministic provider-neutral context selection. The supplied counter measures the
 * serialized candidate prompt for the active provider; it must not be described as exact
 * unless the caller has a verified tokenizer.
 */
class ContextAssembler(
    private val inputBudget: Int,
    private val countSerializedTokens: suspend (List<ModelMessage>) -> Int,
    private val tokenCountKind: TokenCountKind,
    private val tokenizerIdentity: String
) {
    init {
        require(inputBudget > 0)
        require(tokenizerIdentity.isNotBlank())
    }

    suspend fun assemble(items: List<ContextItem>, activeProjectId: String, activeAssistantId: String): ContextAssemblyResult {
        require(activeProjectId.isNotBlank() && activeAssistantId.isNotBlank())
        require(items.map { it.id }.distinct().size == items.size) { "Context item IDs must be unique." }

        val currentRequests = items.filter { it.priority == ContextPriority.CURRENT_REQUEST }
        require(currentRequests.size == 1) { "Exactly one current request is required." }

        val scopedIndices = items.indices.filter { index ->
            val item = items[index]
            val matches = (item.projectId == null || item.projectId == activeProjectId) &&
                (item.assistantId == null || item.assistantId == activeAssistantId)
            if (!matches && item.required) {
                throw IllegalArgumentException("Required context item '${item.id}' is outside the active scope.")
            }
            matches
        }.toSet()
        val omitted = linkedMapOf<String, String>()
        items.indices.filterNot { it in scopedIndices }.forEach { omitted[items[it].id] = "scope_mismatch" }

        val selectedIndices = linkedSetOf<Int>()
        val orderedIndices = scopedIndices.sortedWith(
            compareBy<Int> { items[it].priority.ordinal }.thenBy { items[it].retentionOrder }.thenBy { it }
        )
        for (index in orderedIndices) {
            val candidateIndices = selectedIndices + index
            // Priority and retentionOrder control admission; original input order controls the final transcript.
            val candidateMessages = items.indices.filter { it in candidateIndices }
                .flatMap { items[it].messages ?: listOf(ModelMessage(items[it].role, items[it].content)) }
            val measured = countSerializedTokens(candidateMessages)
            val item = items[index]
            if (measured <= inputBudget) {
                selectedIndices += index
            } else if (item.required) {
                throw ContextBudgetExceededException(
                    "Required context item '${item.id}' exceeds the available input budget."
                )
            } else {
                omitted[item.id] = "input_budget"
            }
        }

        val selected = items.indices.filter { it in selectedIndices }.map { items[it] }
        val messages = selected.flatMap { it.messages ?: listOf(ModelMessage(it.role, it.content)) }
        val measured = countSerializedTokens(messages)
        val report = AssemblyReport(
            includedItemIds = selected.map { it.id },
            omittedItemIds = omitted.keys.toList(),
            omissionReasons = omitted.toMap(),
            measuredInputTokens = measured,
            tokenCountKind = tokenCountKind,
            tokenizerIdentity = tokenizerIdentity,
            inputBudget = inputBudget,
            remainingBudget = (inputBudget - measured).coerceAtLeast(0)
        )
        return ContextAssemblyResult(messages.toList(), report)
    }
}

class ContextBudgetExceededException(message: String) : IllegalArgumentException(message)
