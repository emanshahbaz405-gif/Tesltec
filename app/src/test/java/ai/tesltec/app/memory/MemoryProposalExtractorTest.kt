package ai.tesltec.app.memory

import ai.tesltec.app.chat.StoredChatMessage
import ai.tesltec.core.memory.MemoryRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryProposalExtractorTest {
    private fun message(id: String, role: String, content: String) =
        StoredChatMessage(id, "conversation", role, content, id.hashCode().toLong())

    @Test
    fun proposesPersianDurablePreferenceWithoutPersistingIt() {
        val proposal = MemoryProposalExtractor.extract(
            listOf(message("m1", "user", "از این به بعد ترجیح می‌دهم پاسخ‌های فنی با مراحل اجرایی و جزئیات ارائه شوند.")),
            "project_alpha", "general", emptyList()
        ).single()
        assertEquals("project_alpha", proposal.projectId)
        assertEquals("general", proposal.assistantId)
        assertEquals("preference", proposal.category)
        assertEquals("m1", proposal.sourceMessageId)
        assertTrue(proposal.id.startsWith("mem_auto_"))
    }

    @Test
    fun proposesEnglishDurablePreferenceAndIgnoresAssistantMessages() {
        val proposals = MemoryProposalExtractor.extract(
            listOf(
                message("a1", "assistant", "I prefer concise answers."),
                message("u1", "user", "Going forward, I prefer concise technical summaries with actionable steps.")
            ),
            "project_alpha", "coding", emptyList()
        )
        assertEquals(1, proposals.size)
        assertEquals("coding", proposals.single().assistantId)
    }

    @Test
    fun excludesSensitiveStatementsBeforeTheyCanBecomeProposals() {
        val proposals = MemoryProposalExtractor.extract(
            listOf(
                message("u1", "user", "From now on remember that my password is secret123."),
                message("u2", "user", "Always remember that I take medication for a medical condition.")
            ),
            "project_alpha", "general", emptyList()
        )
        assertTrue(proposals.isEmpty())
    }

    @Test
    fun deduplicatesAgainstExistingMemoryAndWithinConversation() {
        val text = "From now on, I prefer concise answers with a short summary."
        val duplicate = message("u2", "user", text)
        val existing = MemoryRecord("existing", "project_alpha", "preference", text)
        assertTrue(MemoryProposalExtractor.extract(
            listOf(message("u1", "user", text), duplicate),
            "project_alpha", "general", listOf(existing)
        ).isEmpty())
        val firstPass = MemoryProposalExtractor.extract(
            listOf(message("u1", "user", text), duplicate),
            "project_alpha", "general", emptyList()
        )
        assertEquals(1, firstPass.size)
        assertEquals(firstPass.single().id, MemoryProposalExtractor.toRecord(firstPass.single(), text).id)
    }

    @Test
    fun proposalIdentityIsScopedToProjectAndAssistant() {
        val input = listOf(message("u1", "user", "Going forward, I prefer concise answers with practical examples."))
        val general = MemoryProposalExtractor.extract(input, "project_alpha", "general", emptyList()).single()
        val coding = MemoryProposalExtractor.extract(input, "project_alpha", "coding", emptyList()).single()
        val otherProject = MemoryProposalExtractor.extract(input, "project_beta", "general", emptyList()).single()
        assertFalse(general.id == coding.id)
        assertFalse(general.id == otherProject.id)
        assertEquals(null, MemoryProposalExtractor.toRecord(general, general.content).assistantId)
        assertEquals("coding", MemoryProposalExtractor.toRecord(coding, coding.content).assistantId)
    }
    @Test
    fun previouslyResolvedProposalIsNotSuggestedAgain() {
        val text = "Going forward, I prefer concise answers with practical examples."
        val messages = listOf(message("u1", "user", text))
        val initial = MemoryProposalExtractor.extract(messages, "project_alpha", "general", emptyList()).single()
        assertTrue(MemoryProposalExtractor.extract(
            messages, "project_alpha", "general", emptyList(), setOf(initial.id)
        ).isEmpty())
    }

    @Test
    fun rejectsSensitiveEditedProposalAndPrivateLocationDetails() {
        val proposal = MemoryProposalExtractor.extract(
            listOf(message("u1", "user", "From now on, I prefer concise answers with practical examples.")),
            "project_alpha", "general", emptyList()
        ).single()
        assertTrue(MemoryProposalExtractor.isSensitiveContent("Remember my home address at 12 Main Street."))
        assertTrue(MemoryProposalExtractor.isSensitiveContent("از این به بعد آدرس خانه من را یادت باشه."))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MemoryProposalExtractor.toRecord(proposal, "From now on, my password is secret123.")
        }
    }

}
