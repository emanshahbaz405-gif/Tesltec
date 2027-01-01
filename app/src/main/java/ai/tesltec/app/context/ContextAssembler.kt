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
    val trust: ContextTrust = ContextTrust.UNTRUSTED_DATA
) {
    init {
        require(id.isNotBlank()) { "Context item id must not be blank." }
        require(role in setOf("system", "user", "assistant")) { "Unsupported context role." }
        require(content.isNotEmpty()) { "Context item content must not be empty." }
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
    private val countSerializedTokens: (List<ModelMessage>) -> Int,
    private val tokenCountKind: TokenCountKind,
    private val tokenizerIdentity: String
) {
    init {
        require(inputBudget > 0)
        require(tokenizerIdentity.isNotBlank())
    }

    fun assemble(items: List<ContextItem>, activeProjectId: String, activeAssistantId: String): ContextAssemblyResult {
        require(activeProjectId.isNotBlank() && activeAssistantId.isNotBlank())
        require(items.map { it.id }.distinct().size == items.size) { "Context item IDs must be unique." }

        val scoped = items.filter { item ->
            (item.projectId == null || item.projectId == activeProjectId) &&
                (item.assistantId == null || item.assistantId == activeAssistantId)
        }
        val scopeOmitted = items.filterNot { it in scoped }.associate { it.id to "scope_mismatch" }
        val ordered = scoped.withIndex().sortedWith(
            compareBy<IndexedValue<ContextItem>> { it.value.priority.ordinal }.thenBy { it.index }
        ).map { it.value }

        val selected = mutableListOf<ContextItem>()
        val omitted = linkedMapOf<String, String>()
        omitted.putAll(scopeOmitted)
        for (item in ordered) {
            val candidate = selected + item
            val messages = candidate.map { ModelMessage(it.role, it.content) }
            val measured = countSerializedTokens(messages)
            if (measured <= inputBudget) {
                selected += item
            } else if (item.required) {
                throw ContextBudgetExceededException(
                    "Required context item '${item.id}' exceeds the available input budget."
                )
            } else {
                omitted[item.id] = "input_budget"
            }
        }

        val messages = selected.map { ModelMessage(it.role, it.content) }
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
