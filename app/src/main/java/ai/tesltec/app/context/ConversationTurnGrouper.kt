package ai.tesltec.app.context

import ai.tesltec.core.model.ModelMessage

/**
 * Groups a user message with the assistant response(s) that follow it.
 * Orphan assistant messages and system messages remain independent turns.
 * The original message order and roles are preserved exactly.
 */
data class ConversationHistoryTurn(
    val startIndex: Int,
    val messages: List<ModelMessage>
)

object ConversationTurnGrouper {
    fun group(history: List<ModelMessage>): List<ConversationHistoryTurn> {
        val turns = mutableListOf<ConversationHistoryTurn>()
        var pendingStart = -1
        val pending = mutableListOf<ModelMessage>()

        fun flushPending() {
            if (pending.isNotEmpty()) {
                turns += ConversationHistoryTurn(pendingStart, pending.toList())
                pending.clear()
                pendingStart = -1
            }
        }

        history.forEachIndexed { index, message ->
            when (message.role) {
                "user" -> {
                    flushPending()
                    pendingStart = index
                    pending += message
                }
                "assistant" -> {
                    if (pending.isNotEmpty()) {
                        pending += message
                    } else {
                        turns += ConversationHistoryTurn(index, listOf(message))
                    }
                }
                "system" -> {
                    flushPending()
                    turns += ConversationHistoryTurn(index, listOf(message))
                }
                else -> {
                    flushPending()
                    turns += ConversationHistoryTurn(index, listOf(message))
                }
            }
        }
        flushPending()
        return turns
    }
}
