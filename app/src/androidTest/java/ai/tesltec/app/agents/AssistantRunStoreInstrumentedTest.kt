package ai.tesltec.app.agents

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ai.tesltec.app.tools.ToolAuditStore
import ai.tesltec.app.TesltecStartupRecovery

@RunWith(AndroidJUnit4::class)
class AssistantRunStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun cleanDatabase() {
        context.deleteDatabase("tesltec_assistant_runs.db")
        context.deleteDatabase("tesltec_tool_audit.db")
    }

    @After fun closeDatabase() {
        AssistantRunStore(context).close()
        ToolAuditStore(context).close()
    }

    @Test fun encryptedOutputSurvivesStoreRecreationAndIsNotPlaintextInSqlite() {
        val secretOutput = "private assistant result that must remain encrypted"
        val store = AssistantRunStore(context)
        val stepId = store.startStep("run_1", "personal", "conversation_1", "task_1", "general")
        store.finishStep(stepId, secretOutput)

        val database = SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_assistant_runs.db").absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        )
        val ciphertext = database.rawQuery(
            "SELECT output FROM assistant_runs WHERE id = ?",
            arrayOf(stepId)
        ).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getBlob(0)
        }
        database.close()
        assertFalse(String(ciphertext, Charsets.UTF_8).contains(secretOutput))

        store.close()
        val reopened = AssistantRunStore(context)
        val restored = reopened.listProject("personal").single()
        assertEquals(AssistantRunStatus.SUCCEEDED, restored.status)
        assertEquals(secretOutput, restored.output)
        reopened.close()
    }

    @Test fun missingKeystoreKeyFailsClosedWithoutDeletingEncryptedOutput() {
        val original = AssistantRunStore(context)
        val stepId = original.startStep("run_keystore", "personal", "conversation_keystore", "task_keystore", "general")
        original.finishStep(stepId, "encrypted history must remain")
        original.close()

        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry("tesltec.assistant.runs.v1")

        val reopened = AssistantRunStore(context)
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            reopened.listProject("personal")
        }
        val keyStoreAfterFailure = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStoreAfterFailure.containsAlias("tesltec.assistant.runs.v1"))

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_assistant_runs.db").absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        )
        val count = raw.rawQuery(
            "SELECT COUNT(*) FROM assistant_runs WHERE id = ? AND output IS NOT NULL",
            arrayOf(stepId)
        ).use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) }
        raw.close()
        assertEquals(1, count)
        reopened.close()
    }

    @Test fun staleRunningStepsAreRecoveredAsFailedAtProcessStartup() {
        val store = AssistantRunStore(context)
        store.startStep("run_2", "personal", "conversation_2", "task_2", "general")
        store.close()
        val report = TesltecStartupRecovery.recover(context)
        assertEquals(1, report.assistantRunsRecovered)
        val recovered = AssistantRunStore(context).listProject("personal").single()
        assertEquals(AssistantRunStatus.INTERRUPTED, recovered.status)
        assertEquals(null, recovered.output)
        assertFalse(recovered.error.isNullOrBlank())
    }

    @Test fun processStartupAlsoRecoversPendingToolRequests() {
        val runStore = AssistantRunStore(context)
        runStore.startStep("run_3", "ilianalift", "conversation_3", "task_3", "engineering")
        runStore.close()

        val auditStore = ToolAuditStore(context)
        kotlinx.coroutines.runBlocking {
            auditStore.append(
                ai.tesltec.tools.ToolAuditEntry(
                    requestId = "request_3",
                    projectId = "ilianalift",
                    conversationId = "conversation_3",
                    toolId = "project_memory.save_note",
                    risk = ai.tesltec.core.security.RiskLevel.REVERSIBLE_WRITE,
                    decision = "PENDING",
                    outcome = ai.tesltec.tools.ToolCallOutcome.APPROVAL_REQUESTED,
                    occurredAt = System.currentTimeMillis()
                )
            )
        }
        auditStore.close()

        val report = TesltecStartupRecovery.recover(context)
        assertEquals(1, report.assistantRunsRecovered)
        assertEquals(1, report.toolRequestsRecovered)

        val recoveredRun = AssistantRunStore(context).listProject("ilianalift").single()
        assertEquals(AssistantRunStatus.INTERRUPTED, recoveredRun.status)
        val recoveredAudit = ToolAuditStore(context).listProject("ilianalift").first()
        assertEquals(ai.tesltec.tools.ToolCallOutcome.CANCELLED, recoveredAudit.outcome)
        assertEquals("INTERRUPTED", recoveredAudit.decision)
    }

    @Test fun recoveryIsIdempotentAndDoesNotChangeCompletedOrOtherProjectRuns() {
        val store = AssistantRunStore(context)
        val interruptedPersonal = store.startStep("run_personal", "personal", "conversation_a", "task_a", "general")
        val interruptedIliana = store.startStep("run_iliana", "IlianaLift", "conversation_b", "task_b", "engineering")
        val completed = store.startStep("run_done", "personal", "conversation_c", "task_c", "general")
        store.finishStep(completed, "completed output")

        assertEquals(2, store.recoverInterruptedRuns())
        assertEquals(0, store.recoverInterruptedRuns())

        val personal = store.listProject("personal")
        assertEquals(2, personal.size)
        assertEquals(AssistantRunStatus.INTERRUPTED, personal.first { it.id == interruptedPersonal }.status)
        assertEquals(AssistantRunStatus.SUCCEEDED, personal.first { it.id == completed }.status)
        assertEquals("completed output", personal.first { it.id == completed }.output)

        val iliana = store.listProject("IlianaLift")
        assertEquals(1, iliana.size)
        assertEquals(AssistantRunStatus.INTERRUPTED, iliana.single().status)
        store.close()
    }

}
