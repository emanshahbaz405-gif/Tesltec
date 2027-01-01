package ai.tesltec.app.context

import ai.tesltec.core.model.ModelMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationTurnGrouperTest {
    @Test fun emptyHistoryProducesNoTurns() {
        assertEquals(emptyList<ConversationHistoryTurn>(), ConversationTurnGrouper.group(emptyList()))
    }

    @Test fun userAndFollowingAssistantResponsesFormOneTurn() {
        val history = listOf(
            ModelMessage("user", "question"),
            ModelMessage("assistant", "first response"),
            ModelMessage("assistant", "continuation"),
            ModelMessage("user", "next question"),
            ModelMessage("assistant", "next answer")
        )

        val turns = ConversationTurnGrouper.group(history)

        assertEquals(2, turns.size)
        assertEquals(0, turns[0].startIndex)
        assertEquals(history.take(3), turns[0].messages)
        assertEquals(3, turns[1].startIndex)
        assertEquals(history.drop(3), turns[1].messages)
    }

    @Test fun orphanAssistantAndSystemMessagesArePreservedAsIndependentTurns() {
        val history = listOf(
            ModelMessage("assistant", "orphan"),
            ModelMessage("system", "system note"),
            ModelMessage("user", "question"),
            ModelMessage("assistant", "answer"),
            ModelMessage("system", "later system note")
        )

        val turns = ConversationTurnGrouper.group(history)

        assertEquals(listOf(0, 1, 2, 4), turns.map { it.startIndex })
        assertEquals(listOf(listOf(history[0]), listOf(history[1]), history.subList(2, 4), listOf(history[4])), turns.map { it.messages })
    }

    @Test fun unansweredUserAndConsecutiveUsersAreNotDiscarded() {
        val history = listOf(
            ModelMessage("user", "first unanswered"),
            ModelMessage("user", "second unanswered"),
            ModelMessage("assistant", "answer to second")
        )

        val turns = ConversationTurnGrouper.group(history)

        assertEquals(listOf(listOf(history[0]), history.drop(1)), turns.map { it.messages })
    }
}
