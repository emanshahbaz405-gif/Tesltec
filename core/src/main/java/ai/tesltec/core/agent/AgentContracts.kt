package ai.tesltec.core.agent

/** Stable contracts for the Tesltec orchestration layer. */
data class AgentRequest(
    val conversationId: String,
    val text: String,
    val projectId: String? = null,
)

data class AgentReply(
    val text: String,
    val isFinal: Boolean = true,
)

interface AgentEngine {
    suspend fun respond(request: AgentRequest): AgentReply
}
