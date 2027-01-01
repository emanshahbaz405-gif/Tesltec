package ai.tesltec.app.context

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class ContextAssemblerTest {
    private fun assemble(assembler: ContextAssembler, items: List<ContextItem>) = runBlocking { assembler.assemble(items, "p1", "a1") }

    private fun item(
        id: String,
        role: String = "user",
        content: String = id,
        priority: ContextPriority = ContextPriority.RETRIEVED_EVIDENCE,
        required: Boolean = false,
        projectId: String? = null,
        assistantId: String? = null,
        retentionOrder: Int = 0,
        trust: ContextTrust = ContextTrust.UNTRUSTED_DATA
    ) = ContextItem(id, role, content, priority, required, sourceId = id, projectId = projectId, assistantId = assistantId, retentionOrder = retentionOrder, trust = trust)

    @Test fun requiredPolicyAndCurrentRequestArePreserved() {
        val assembler = ContextAssembler(100, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.ESTIMATE, "test-char-counter")
        val policy = item("policy", "system", "policy", ContextPriority.SYSTEM_POLICY, true, trust = ContextTrust.TRUSTED_POLICY)
        val request = item("request", "user", "درخواست فارسی", ContextPriority.CURRENT_REQUEST, true)
        val result = assemble(assembler, listOf(policy, request))
        assertEquals(listOf("policy", "request"), result.report.includedItemIds)
        assertEquals("درخواست فارسی", result.messages.last().content)
    }

    @Test fun optionalItemsAreOmittedWholeAndReported() {
        val assembler = ContextAssembler(8, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture-tokenizer-v1")
        val request = item("request", content = "ask", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val evidence = item("evidence", content = "long-evidence", priority = ContextPriority.RETRIEVED_EVIDENCE)
        val result = assemble(assembler, listOf(evidence, request))
        assertEquals(listOf("request"), result.report.includedItemIds)
        assertEquals(listOf("evidence"), result.report.omittedItemIds)
        assertEquals("input_budget", result.report.omissionReasons["evidence"])
    }

    @Test fun projectAndAssistantScopesAreEnforced() {
        val assembler = ContextAssembler(100, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.ESTIMATE, "test")
        val allowed = item("allowed", projectId = "p1", assistantId = "a1")
        val wrongProject = item("wrong-project", projectId = "p2")
        val wrongAssistant = item("wrong-assistant", assistantId = "a2")
        val request = item("request", content = "ask", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val result = assemble(assembler, listOf(allowed, wrongProject, wrongAssistant, request))
        assertEquals(listOf("allowed", "request"), result.report.includedItemIds)
        assertEquals(setOf("wrong-project", "wrong-assistant"), result.report.omittedItemIds.toSet())
    }

    @Test fun requiredOverflowFailsInsteadOfTruncating() {
        val assembler = ContextAssembler(3, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val request = item("request", content = "too-long", priority = ContextPriority.CURRENT_REQUEST, required = true)
        try {
            runBlocking { assembler.assemble(listOf(request), "p1", "a1") }
            fail("Expected required context overflow to fail.")
        } catch (_: ContextBudgetExceededException) { }
    }

    @Test fun outputKeepsConversationOrderWhilePriorityControlsAdmission() {
        val assembler = ContextAssembler(100, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.ESTIMATE, "test")
        val evidence = item("evidence", content = "e", priority = ContextPriority.RETRIEVED_EVIDENCE)
        val memory = item("memory", content = "m", priority = ContextPriority.PROJECT_MEMORY)
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val result = assemble(assembler, listOf(evidence, memory, request))
        assertEquals(listOf("evidence", "memory", "request"), result.report.includedItemIds)
        assertEquals(listOf("e", "m", "r"), result.messages.map { it.content })
    }

    @Test fun higherPriorityOptionalContextWinsWhenBudgetIsTight() {
        val assembler = ContextAssembler(2, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val evidence = item("evidence", content = "e", priority = ContextPriority.RETRIEVED_EVIDENCE)
        val memory = item("memory", content = "m", priority = ContextPriority.PROJECT_MEMORY)
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val result = assemble(assembler, listOf(evidence, memory, request))
        assertEquals(listOf("memory", "request"), result.report.includedItemIds)
        assertEquals(listOf("evidence"), result.report.omittedItemIds)
        assertEquals(listOf("m", "r"), result.messages.map { it.content })
    }

    @Test fun newestConversationContextIsAdmittedBeforeOlderTurns() {
        val assembler = ContextAssembler(2, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val oldTurn = item("old-turn", content = "o", priority = ContextPriority.RECENT_CONVERSATION, retentionOrder = 2)
        val newTurn = item("new-turn", content = "n", priority = ContextPriority.RECENT_CONVERSATION, retentionOrder = 1)
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val result = assemble(assembler, listOf(oldTurn, newTurn, request))
        assertEquals(listOf("new-turn", "request"), result.report.includedItemIds)
        assertEquals(listOf("n", "r"), result.messages.map { it.content })
        assertEquals(listOf("old-turn"), result.report.omittedItemIds)
    }

    @Test fun requiredContextCannotCrossProjectBoundary() {
        val assembler = ContextAssembler(100, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.ESTIMATE, "test")
        val policy = item("policy", "system", "policy", ContextPriority.SYSTEM_POLICY, true, projectId = "other", trust = ContextTrust.TRUSTED_POLICY)
        val request = item("request", content = "ask", priority = ContextPriority.CURRENT_REQUEST, required = true)
        try {
            assemble(assembler, listOf(policy, request))
            fail("Required context from another project must not be silently omitted.")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun groupedConversationTurnIsIncludedWithAllItsMessages() {
        val assembler = ContextAssembler(3, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val turnMessages = listOf(
            ai.tesltec.core.model.ModelMessage("user", "q"),
            ai.tesltec.core.model.ModelMessage("assistant", "a")
        )
        val turn = ContextItem(
            id = "history-turn-0", role = "user", content = "q\\na",
            priority = ContextPriority.RECENT_CONVERSATION, required = false,
            retentionOrder = 0, messages = turnMessages
        )
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)

        val result = assemble(assembler, listOf(turn, request))

        assertEquals(listOf("history-turn-0", "request"), result.report.includedItemIds)
        assertEquals(turnMessages + ai.tesltec.core.model.ModelMessage("user", "r"), result.messages)
    }

    @Test fun groupedConversationTurnIsOmittedAsAWholeWhenItDoesNotFit() {
        val assembler = ContextAssembler(2, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val turnMessages = listOf(
            ai.tesltec.core.model.ModelMessage("user", "q"),
            ai.tesltec.core.model.ModelMessage("assistant", "a")
        )
        val turn = ContextItem(
            id = "history-turn-0", role = "user", content = "q\\na",
            priority = ContextPriority.RECENT_CONVERSATION, required = false,
            retentionOrder = 0, messages = turnMessages
        )
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)

        val result = assemble(assembler, listOf(turn, request))

        assertEquals(listOf("request"), result.report.includedItemIds)
        assertEquals(listOf("history-turn-0"), result.report.omittedItemIds)
        assertEquals(listOf(ai.tesltec.core.model.ModelMessage("user", "r")), result.messages)
    }

    @Test fun newestCompleteTurnWinsOverOlderTurnUnderBudgetPressure() {
        val assembler = ContextAssembler(3, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val olderMessages = listOf(
            ai.tesltec.core.model.ModelMessage("user", "o"),
            ai.tesltec.core.model.ModelMessage("assistant", "x")
        )
        val newerMessages = listOf(
            ai.tesltec.core.model.ModelMessage("user", "n"),
            ai.tesltec.core.model.ModelMessage("assistant", "y")
        )
        val older = ContextItem(
            id = "history-turn-old", role = "user", content = "ox",
            priority = ContextPriority.RECENT_CONVERSATION, required = false,
            retentionOrder = 2, messages = olderMessages
        )
        val newer = ContextItem(
            id = "history-turn-new", role = "user", content = "ny",
            priority = ContextPriority.RECENT_CONVERSATION, required = false,
            retentionOrder = 1, messages = newerMessages
        )
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)

        val result = assemble(assembler, listOf(older, newer, request))

        assertEquals(listOf("history-turn-new", "request"), result.report.includedItemIds)
        assertEquals(listOf("history-turn-old"), result.report.omittedItemIds)
        assertEquals(newerMessages + ai.tesltec.core.model.ModelMessage("user", "r"), result.messages)
    }

    @Test fun memoryAndDocumentEvidenceRemainIndependentlyBudgetable() {
        val assembler = ContextAssembler(5, { messages -> messages.sumOf { it.content.length } }, TokenCountKind.EXACT, "fixture")
        val policy = item("policy", "system", "p", ContextPriority.SYSTEM_POLICY, true, trust = ContextTrust.TRUSTED_POLICY)
        val memory = ContextItem(
            id = "memory-note-1", role = "system", content = "m",
            priority = ContextPriority.PROJECT_MEMORY, required = false,
            sourceId = "note-1", projectId = "p1", assistantId = "a1",
            trust = ContextTrust.UNTRUSTED_DATA
        )
        val documentA = ContextItem(
            id = "document-a-chunk-0", role = "system", content = "d",
            priority = ContextPriority.RETRIEVED_EVIDENCE, required = false,
            sourceId = "document-a", projectId = "p1", assistantId = "a1",
            trust = ContextTrust.UNTRUSTED_DATA
        )
        val request = item("request", content = "r", priority = ContextPriority.CURRENT_REQUEST, required = true)
        val result = assemble(assembler, listOf(policy, memory, documentA, request))
        assertEquals(listOf("policy", "memory-note-1", "document-a-chunk-0", "request"), result.report.includedItemIds)
        assertEquals(listOf("p", "m", "d", "r"), result.messages.map { it.content })
    }

}
