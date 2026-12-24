package ai.tesltec.tools

import ai.tesltec.core.security.RiskLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {
    private class RecordingAudit : ToolAuditSink {
        val entries = mutableListOf<ToolAuditEntry>()
        override suspend fun append(entry: ToolAuditEntry) { entries += entry }
    }

    private class FakeTool(
        override val descriptor: ToolDescriptor,
        private val action: suspend (Map<String, String>) -> String = { "ok" }
    ) : TesltecTool {
        var executions = 0
        override suspend fun execute(arguments: Map<String, String>): String {
            executions++
            return action(arguments)
        }
    }

    private fun request(toolId: String) = ToolCallRequest(
        requestId = "req-1",
        projectId = "personal",
        conversationId = "conv-1",
        toolId = toolId,
        arguments = emptyMap()
    )

    @Test fun readOnlyToolExecutesWithoutApprovalAndIsAudited() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("read.test", "Read", RiskLevel.READ_ONLY, false))
        registry.register(tool)
        val audit = RecordingAudit()
        val result = registry.execute(request("read.test"), ToolApprovalGate { _, _ ->
            error("Read-only tools must not request approval")
        }, audit)

        assertEquals(ToolCallOutcome.SUCCEEDED, result.outcome)
        assertEquals(1, tool.executions)
        assertEquals(
            listOf(ToolCallOutcome.STARTED, ToolCallOutcome.EXECUTING, ToolCallOutcome.SUCCEEDED),
            audit.entries.map { it.outcome }
        )
    }

    @Test fun writeToolExecutesOnlyAfterExplicitApproval() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val result = registry.execute(request("write.test"), ToolApprovalGate { _, descriptor ->
            assertEquals("write.test", descriptor.id)
            ToolApprovalDecision.APPROVED
        }, audit)

        assertEquals(ToolCallOutcome.SUCCEEDED, result.outcome)
        assertEquals(1, tool.executions)
        assertEquals(
            listOf(ToolCallOutcome.STARTED, ToolCallOutcome.APPROVAL_REQUESTED, ToolCallOutcome.APPROVED,
                ToolCallOutcome.EXECUTING, ToolCallOutcome.SUCCEEDED),
            audit.entries.map { it.outcome }
        )
    }

    @Test fun deniedWriteNeverInvokesExecutor() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val result = registry.execute(request("write.test"), ToolApprovalGate { _, _ ->
            ToolApprovalDecision.DENIED
        }, audit)

        assertEquals(ToolCallOutcome.DENIED, result.outcome)
        assertEquals(0, tool.executions)
        assertEquals(ToolCallOutcome.DENIED, audit.entries.last().outcome)
        assertFalse(audit.entries.any { it.outcome == ToolCallOutcome.EXECUTING })
    }

    @Test fun cancelledApprovalNeverInvokesExecutor() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val result = registry.execute(request("write.test"), ToolApprovalGate { _, _ ->
            ToolApprovalDecision.CANCELLED
        }, audit)

        assertEquals(ToolCallOutcome.CANCELLED, result.outcome)
        assertEquals(0, tool.executions)
        assertEquals(ToolCallOutcome.CANCELLED, audit.entries.last().outcome)
    }


    @Test fun duplicateRequestIdIsRejectedAndAudited() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val approval = ToolApprovalGate { _, _ -> ToolApprovalDecision.APPROVED }
        assertEquals(ToolCallOutcome.SUCCEEDED, registry.execute(request("write.test"), approval, audit).outcome)
        val duplicate = registry.execute(request("write.test"), approval, audit)
        assertEquals(ToolCallOutcome.DUPLICATE, duplicate.outcome)
        assertEquals(1, tool.executions)
        assertEquals(ToolCallOutcome.DUPLICATE, audit.entries.last().outcome)
    }

    @Test fun duplicateWhileApprovalIsPendingCannotOpenSecondApproval() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val waiting = CompletableDeferred<Unit>()
        val decision = CompletableDeferred<ToolApprovalDecision>()
        val first = async {
            registry.execute(request("write.test"), ToolApprovalGate { _, _ -> waiting.complete(Unit); decision.await() }, audit)
        }
        withTimeout(2_000) { waiting.await() }
        val duplicate = registry.execute(request("write.test"), ToolApprovalGate { _, _ -> error("Duplicate request must not prompt again") }, audit)
        assertEquals(ToolCallOutcome.DUPLICATE, duplicate.outcome)
        assertEquals(0, tool.executions)
        decision.complete(ToolApprovalDecision.APPROVED)
        assertEquals(ToolCallOutcome.SUCCEEDED, first.await().outcome)
        assertEquals(1, tool.executions)
    }

    @Test fun cancellationDuringApprovalIsAuditedAndDoesNotExecute() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE))
        registry.register(tool)
        val audit = RecordingAudit()
        val waiting = CompletableDeferred<Unit>()
        val pending = launch { registry.execute(request("write.test"), ToolApprovalGate { _, _ -> waiting.complete(Unit); awaitCancellation() }, audit) }
        withTimeout(2_000) { waiting.await() }
        pending.cancelAndJoin()
        assertEquals(0, tool.executions)
        assertEquals(ToolCallOutcome.CANCELLED, audit.entries.last().outcome)
    }

    @Test fun cancellationDuringExecutionIsAudited() = runBlocking {
        val registry = ToolRegistry()
        val executing = CompletableDeferred<Unit>()
        val tool = FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)) { executing.complete(Unit); awaitCancellation() }
        registry.register(tool)
        val audit = RecordingAudit()
        val pending = launch { registry.execute(request("write.test"), ToolApprovalGate { _, _ -> ToolApprovalDecision.APPROVED }, audit) }
        withTimeout(2_000) { executing.await() }
        pending.cancelAndJoin()
        assertEquals(1, tool.executions)
        assertEquals(ToolCallOutcome.CANCELLED, audit.entries.last().outcome)
        assertFalse(audit.entries.any { it.outcome == ToolCallOutcome.SUCCEEDED })
    }

    @Test fun executorFailureIsRecorded() = runBlocking {
        val registry = ToolRegistry()
        registry.register(FakeTool(ToolDescriptor("write.test", "Write", RiskLevel.REVERSIBLE_WRITE)) {
            error("deliberate failure")
        })
        val audit = RecordingAudit()
        val result = registry.execute(request("write.test"), ToolApprovalGate { _, _ ->
            ToolApprovalDecision.APPROVED
        }, audit)

        assertEquals(ToolCallOutcome.FAILED, result.outcome)
        assertTrue(audit.entries.any { it.outcome == ToolCallOutcome.FAILED && it.error == "deliberate failure" })
    }

    @Test fun projectScopedToolCannotAccessAnotherWorkspace() = runBlocking {
        val registry = ToolRegistry()
        val tool = FakeTool(ToolDescriptor("project.read", "Project read", RiskLevel.READ_ONLY, false))
        registry.register(tool)
        val audit = RecordingAudit()
        val mismatched = request("project.read").copy(arguments = mapOf("project_id" to "ilianalift"))
        try {
            registry.execute(mismatched, ToolApprovalGate { _, _ -> error("Approval must not be reached") }, audit)
            throw AssertionError("Cross-project request was accepted")
        } catch (_: IllegalArgumentException) { }
        assertEquals(0, tool.executions)
        assertTrue(audit.entries.isEmpty())
    }

    @Test fun discoveredToolCanBeReplacedAfterReconnectAndUnregistered() {
        val registry = ToolRegistry()
        val first = FakeTool(ToolDescriptor("mcp_server_lookup", "Lookup v1", RiskLevel.READ_ONLY))
        val second = FakeTool(ToolDescriptor("mcp_server_lookup", "Lookup v2", RiskLevel.READ_ONLY))
        registry.register(first)
        registry.registerOrReplace(second)
        assertEquals("Lookup v2", registry.find("mcp_server_lookup")?.descriptor?.title)
        assertTrue(registry.unregister("mcp_server_lookup"))
        assertEquals(null, registry.find("mcp_server_lookup"))
    }

    @Test fun duplicateToolIdsAreRejected() {
        val registry = ToolRegistry()
        registry.register(FakeTool(ToolDescriptor("same", "First", RiskLevel.READ_ONLY)))
        try {
            registry.register(FakeTool(ToolDescriptor("same", "Second", RiskLevel.READ_ONLY)))
            throw AssertionError("Duplicate tool ID was accepted")
        } catch (_: IllegalStateException) { }
    }
}
