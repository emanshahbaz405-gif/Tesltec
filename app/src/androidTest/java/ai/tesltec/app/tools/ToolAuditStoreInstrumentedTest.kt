package ai.tesltec.app.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.ToolAuditEntry
import ai.tesltec.tools.ToolCallOutcome
import ai.tesltec.tools.ToolRegistry
import ai.tesltec.tools.ToolCallRequest
import ai.tesltec.tools.ToolApprovalGate
import ai.tesltec.tools.ToolApprovalDecision
import ai.tesltec.tools.ToolDescriptor
import ai.tesltec.tools.TesltecTool
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolAuditStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun cleanDatabase() {
        context.deleteDatabase("tesltec_tool_audit.db")
    }

    @Test fun pendingApprovalIsClosedAsInterruptedAfterRestart() = runBlocking {
        val store = ToolAuditStore(context)
        store.append(
            ToolAuditEntry("request_pending", "personal", "conversation_3", "project_memory.save_note",
                RiskLevel.REVERSIBLE_WRITE, "REQUESTED", ToolCallOutcome.STARTED, 2_000L)
        )
        store.append(
            ToolAuditEntry("request_pending", "personal", "conversation_3", "project_memory.save_note",
                RiskLevel.REVERSIBLE_WRITE, "PENDING", ToolCallOutcome.APPROVAL_REQUESTED, 2_001L)
        )
        store.close()

        val reopened = ToolAuditStore(context)
        assertEquals(1, reopened.recoverInterruptedRequests())
        val latest = reopened.listProject("personal", 20).maxBy { it.occurredAt }
        assertEquals("INTERRUPTED", latest.decision)
        assertEquals(ToolCallOutcome.CANCELLED, latest.outcome)
        assertEquals(0, reopened.recoverInterruptedRequests())
        reopened.close()
    }


    @Test fun requestClaimSurvivesStoreRecreationAndRejectsReplay() = runBlocking {
        val first = ToolAuditStore(context)
        assertEquals(true, first.claimRequest("durable_request_1"))
        first.close()
        val reopened = ToolAuditStore(context)
        assertEquals(false, reopened.claimRequest("durable_request_1"))
        assertEquals(true, reopened.claimRequest("durable_request_2"))
        reopened.close()
    }


    @Test fun registryRejectsSameRequestAfterProcessStoreRecreation() = runBlocking {
        var executions = 0
        val request = ToolCallRequest("replay_after_restart", "personal", "conversation_4", "write.test", emptyMap())
        val firstStore = ToolAuditStore(context)
        val firstRegistry = ToolRegistry()
        firstRegistry.register(object : TesltecTool {
            override val descriptor = ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)
            override suspend fun execute(arguments: Map<String, String>): String { executions++; return "done" }
        })
        val approval = ToolApprovalGate { _, _ -> ToolApprovalDecision.APPROVED }
        assertEquals(ToolCallOutcome.SUCCEEDED, firstRegistry.execute(request, approval, firstStore).outcome)
        firstStore.close()

        val reopenedStore = ToolAuditStore(context)
        val restartedRegistry = ToolRegistry()
        restartedRegistry.register(object : TesltecTool {
            override val descriptor = ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)
            override suspend fun execute(arguments: Map<String, String>): String { executions++; return "done" }
        })
        val replay = restartedRegistry.execute(request, approval, reopenedStore)
        assertEquals(ToolCallOutcome.DUPLICATE, replay.outcome)
        assertEquals(1, executions)
        assertEquals(ToolCallOutcome.DUPLICATE, reopenedStore.listProject("personal", 20).first().outcome)
        reopenedStore.close()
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

    @Test fun registryDenialAndUserCancellationArePersistedWithoutExecution() = runBlocking {
        var executions = 0
        val registry = ToolRegistry()
        registry.register(object : TesltecTool {
            override val descriptor = ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)
            override suspend fun execute(arguments: Map<String, String>): String {
                executions++
                return "done"
            }
        })
        val store = ToolAuditStore(context)
        val deniedRequest = ToolCallRequest("denied_integration", "personal", "conversation_5", "write.test", emptyMap())
        val cancelledRequest = ToolCallRequest("cancelled_integration", "personal", "conversation_5", "write.test", emptyMap())

        val denied = registry.execute(deniedRequest, ToolApprovalGate { _, _ ->
            ToolApprovalDecision.DENIED
        }, store)
        val cancelled = registry.execute(cancelledRequest, ToolApprovalGate { _, _ ->
            ToolApprovalDecision.CANCELLED
        }, store)

        assertEquals(ToolCallOutcome.DENIED, denied.outcome)
        assertEquals(ToolCallOutcome.CANCELLED, cancelled.outcome)
        assertEquals(0, executions)
        val persisted = store.listProject("personal", 100)
        val deniedEvents = persisted.filter { it.requestId == deniedRequest.requestId }
        val cancelledEvents = persisted.filter { it.requestId == cancelledRequest.requestId }
        assertEquals(setOf("REQUESTED", "PENDING", "DENIED"), deniedEvents.map { it.decision }.toSet())
        assertEquals(setOf("REQUESTED", "PENDING", "CANCELLED"), cancelledEvents.map { it.decision }.toSet())
        assertFalse(persisted.any { it.requestId in setOf(deniedRequest.requestId, cancelledRequest.requestId) &&
            it.outcome == ToolCallOutcome.EXECUTING })
        store.close()
    }

    @Test fun registryCancellationWhileAwaitingApprovalIsPersisted() = runBlocking {
        var executions = 0
        val registry = ToolRegistry()
        registry.register(object : TesltecTool {
            override val descriptor = ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)
            override suspend fun execute(arguments: Map<String, String>): String {
                executions++
                return "done"
            }
        })
        val store = ToolAuditStore(context)
        val enteredApproval = CompletableDeferred<Unit>()
        val request = ToolCallRequest("approval_cancel_integration", "personal", "conversation_6", "write.test", emptyMap())
        val pending = launch {
            registry.execute(request, ToolApprovalGate { _, _ ->
                enteredApproval.complete(Unit)
                awaitCancellation()
            }, store)
        }
        withTimeout(2_000) { enteredApproval.await() }
        pending.cancelAndJoin()

        val events = store.listProject("personal", 100).filter { it.requestId == request.requestId }
        assertEquals(0, executions)
        assertTrue(events.any { it.decision == "CANCELLED" && it.outcome == ToolCallOutcome.CANCELLED })
        assertFalse(events.any { it.outcome == ToolCallOutcome.EXECUTING })
        store.close()
    }

    @Test fun registryCancellationDuringExecutionIsPersisted() = runBlocking {
        val enteredExecution = CompletableDeferred<Unit>()
        val registry = ToolRegistry()
        var executions = 0
        registry.register(object : TesltecTool {
            override val descriptor = ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)
            override suspend fun execute(arguments: Map<String, String>): String {
                executions++
                enteredExecution.complete(Unit)
                awaitCancellation()
            }
        })
        val store = ToolAuditStore(context)
        val request = ToolCallRequest("execution_cancel_integration", "personal", "conversation_7", "write.test", emptyMap())
        val pending = launch {
            registry.execute(request, ToolApprovalGate { _, _ -> ToolApprovalDecision.APPROVED }, store)
        }
        withTimeout(2_000) { enteredExecution.await() }
        pending.cancelAndJoin()

        val events = store.listProject("personal", 100).filter { it.requestId == request.requestId }
        assertEquals(1, executions)
        assertTrue(events.any { it.decision == "APPROVED" && it.outcome == ToolCallOutcome.APPROVED })
        assertTrue(events.any { it.decision == "EXECUTING" && it.outcome == ToolCallOutcome.EXECUTING })
        assertTrue(events.any { it.decision == "CANCELLED" && it.outcome == ToolCallOutcome.CANCELLED })
        assertFalse(events.any { it.outcome == ToolCallOutcome.SUCCEEDED })
        store.close()
    }

}
