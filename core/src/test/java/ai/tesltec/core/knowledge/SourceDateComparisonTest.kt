package ai.tesltec.core.knowledge

import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceDateComparisonTest {
    private class Scripted(private vararg val replies: String) : ModelProvider {
        val prompts = mutableListOf<String>()
        override val id = "scripted"
        override suspend fun complete(messages: List<ModelMessage>): ModelMessage {
            prompts += messages.last().content
            return ModelMessage("assistant", replies[prompts.size - 1])
        }
    }

    private val a = EvidenceSource("source-a", "A", "Installed: 2024-01-15.")
    private val b = EvidenceSource("source-b", "B", "Installed: 2024-03-20.")
    private val c = EvidenceSource("source-c", "C", "تاریخ نصب: ۲۰۲۴-۰۱-۱۵")
    private val empty = EvidenceSource("source-d", "D", "No date here.")

    private fun run(sources: List<EvidenceSource>, vararg replies: String) =
        runBlocking { SourceDateComparison(Scripted(*replies)).compare("Installation date?", sources) }

    @Test fun differentDatesAreAConflict() {
        val result = run(listOf(a, b), "2024-01-15", "2024-03-20")
        assertEquals(DateDecision.CONFLICT, result.decision)
        assertNull(result.agreedDate)
        assertEquals(listOf("2024-01-15", "2024-03-20"), result.sources.map { it.date })
    }

    @Test fun persianDigitsCompareEqual() {
        val result = run(listOf(a, c), "2024-01-15", "۲۰۲۴-۰۱-۱۵")
        assertEquals("2024-01-15", result.agreedDate)
    }

    @Test fun inventedOrBorrowedDateIsRejected() {
        val result = run(listOf(a, b), "2024-01-15", "2024-01-15")
        assertEquals(DateDecision.INCOMPLETE, result.decision)
        assertEquals(ExtractionStatus.REJECTED, result.sources[1].status)
    }

    @Test fun proseReplyIsNotRepaired() =
        assertEquals(DateDecision.INCOMPLETE, run(listOf(a), "The date is 2024-01-15").decision)

    @Test fun notFoundIsTrustedOnlyWithoutDates() {
        assertEquals(DateDecision.NOT_FOUND, run(listOf(empty), "NOT_FOUND").decision)
        assertEquals(DateDecision.INCOMPLETE, run(listOf(a), "NOT_FOUND").decision)
    }

    @Test fun eachPromptContainsOnlyItsOwnSource() {
        val provider = Scripted("2024-01-15", "2024-03-20")
        runBlocking { SourceDateComparison(provider).compare("Date?", listOf(a, b)) }
        assertTrue("source-a" in provider.prompts[0] && "source-b" !in provider.prompts[0])
        assertTrue("source-b" in provider.prompts[1] && "source-a" !in provider.prompts[1])
    }
}
