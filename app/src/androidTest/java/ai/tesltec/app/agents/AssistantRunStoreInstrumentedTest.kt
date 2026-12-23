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

@RunWith(AndroidJUnit4::class)
class AssistantRunStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun cleanDatabase() {
        context.deleteDatabase("tesltec_assistant_runs.db")
    }

    @After fun closeDatabase() {
        AssistantRunStore(context).close()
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

    @Test fun staleRunningStepsAreRecoveredAsFailedAfterRestart() {
        val store = AssistantRunStore(context)
        store.startStep("run_2", "personal", "conversation_2", "task_2", "general")
        assertEquals(1, store.recoverInterruptedRuns())
        val recovered = store.listProject("personal").single()
        assertEquals(AssistantRunStatus.FAILED, recovered.status)
        assertEquals(null, recovered.output)
        assertFalse(recovered.error.isNullOrBlank())
        store.close()
    }
}
