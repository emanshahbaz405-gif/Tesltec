package ai.tesltec.app

import android.app.Application
import android.content.Context
import android.util.Log
import ai.tesltec.app.agents.AssistantRunStore
import ai.tesltec.app.tools.ToolAuditStore
import kotlinx.coroutines.runBlocking

data class StartupRecoveryReport(
    val assistantRunsRecovered: Int,
    val toolRequestsRecovered: Int,
    val errors: List<String>
)

/** Runs exactly once per Android process, before any Activity can display active run state. */
object TesltecStartupRecovery {
    fun recover(context: Context): StartupRecoveryReport {
        val errors = mutableListOf<String>()
        val recoveredRuns = runCatching {
            AssistantRunStore(context).let { store ->
                try { store.recoverInterruptedRuns() } finally { store.close() }
            }
        }.getOrElse { errors += "assistant-runs: ${it.message ?: it.javaClass.simpleName}"; 0 }

        val recoveredTools = runCatching {
            runBlocking {
                ToolAuditStore(context).let { store ->
                    try { store.recoverInterruptedRequests() } finally { store.close() }
                }
            }
        }.getOrElse { errors += "tool-requests: ${it.message ?: it.javaClass.simpleName}"; 0 }

        return StartupRecoveryReport(recoveredRuns, recoveredTools, errors)
    }
}

class TesltecApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val report = TesltecStartupRecovery.recover(this)
        if (report.errors.isEmpty()) {
            Log.i(TAG, "Startup recovery completed: runs=${report.assistantRunsRecovered}, tools=${report.toolRequestsRecovered}")
        } else {
            Log.e(TAG, "Startup recovery completed with errors: ${report.errors.joinToString()}")
        }
    }

    private companion object {
        const val TAG = "TesltecStartup"
    }
}
