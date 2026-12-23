package ai.tesltec.app.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.ToolAuditEntry
import ai.tesltec.tools.ToolCallOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolAuditStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun cleanDatabase() {
        context.deleteDatabase("tesltec_tool_audit.db")
    }

    @Test fun auditLifecycleEventsPersistAcrossStoreRecreation() = runBlocking {
        val store = ToolAuditStore(context)
        val events = listOf(
            "REQUESTED" to ToolCallOutcome.STARTED,
            "PENDING" to ToolCallOutcome.APPROVAL_REQUESTED,
            "APPROVED" to ToolCallOutcome.APPROVED,
            "EXECUTING" to ToolCallOutcome.EXECUTING,
            "SUCCEEDED" to ToolCallOutcome.SUCCEEDED
        )
        events.forEachIndexed { index, (decision, outcome) ->
            store.append(
                ToolAuditEntry(
                    requestId = "request_1",
                    projectId = "personal",
                    conversationId = "conversation_1",
                    toolId = "project_memory.save_note",
                    risk = RiskLevel.REVERSIBLE_WRITE,
                    decision = decision,
                    outcome = outcome,
                    occurredAt = 1_000L + index
                )
            )
        }
        store.close()

        val reopened = ToolAuditStore(context)
        val persisted = reopened.listProject("personal", 20).sortedBy { it.occurredAt }
        assertEquals(events.map { it.first }, persisted.map { it.decision })
        assertEquals(events.map { it.second }, persisted.map { it.outcome })
        assertEquals(5, persisted.size)
        reopened.close()
    }
}
