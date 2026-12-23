package ai.tesltec.app.tools

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.ToolAuditEntry
import ai.tesltec.tools.ToolAuditSink
import ai.tesltec.tools.ToolCallOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StoredToolAudit(
    val requestId: String,
    val projectId: String,
    val conversationId: String,
    val toolId: String,
    val risk: RiskLevel,
    val decision: String,
    val outcome: ToolCallOutcome,
    val occurredAt: Long,
    val error: String?
)

/** Append-only audit metadata. Tool arguments and secret values are deliberately never stored. */
class ToolAuditStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, DB_NAME, null, DB_VERSION
), ToolAuditSink {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE tool_audit (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                request_id TEXT NOT NULL,
                project_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                tool_id TEXT NOT NULL,
                risk TEXT NOT NULL,
                decision TEXT NOT NULL,
                outcome TEXT NOT NULL,
                occurred_at INTEGER NOT NULL,
                error TEXT
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX tool_audit_project_time ON tool_audit(project_id, occurred_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت گزارش حسابرسی ابزارها باید صریح باشد.")
    }

    override suspend fun append(entry: ToolAuditEntry) {
        validate(entry.requestId, 100); validate(entry.projectId, 80)
        validate(entry.conversationId, 100); validate(entry.toolId, 128)
        require(entry.decision in setOf("REQUESTED", "PENDING", "APPROVED", "DENIED", "CANCELLED", "EXECUTING", "SUCCEEDED", "FAILED", "READ_ONLY"))
        withContext(Dispatchers.IO) {
            writableDatabase.insertOrThrow("tool_audit", null, ContentValues().apply {
                put("request_id", entry.requestId); put("project_id", entry.projectId)
                put("conversation_id", entry.conversationId); put("tool_id", entry.toolId)
                put("risk", entry.risk.name); put("decision", entry.decision)
                put("outcome", entry.outcome.name); put("occurred_at", entry.occurredAt)
                entry.error?.take(500)?.let { put("error", it) } ?: putNull("error")
            })
        }
    }

    @Synchronized
    fun listProject(projectId: String, limit: Int = 100): List<StoredToolAudit> {
        validate(projectId, 80)
        require(limit in 1..500)
        val rows = mutableListOf<StoredToolAudit>()
        readableDatabase.query(
            "tool_audit",
            arrayOf("request_id", "project_id", "conversation_id", "tool_id", "risk",
                "decision", "outcome", "occurred_at", "error"),
            "project_id = ?", arrayOf(projectId), null, null, "occurred_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) rows += StoredToolAudit(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                RiskLevel.valueOf(cursor.getString(4)), cursor.getString(5),
                ToolCallOutcome.valueOf(cursor.getString(6)), cursor.getLong(7),
                if (cursor.isNull(8)) null else cursor.getString(8)
            )
        }
        return rows
    }

    private fun validate(value: String, max: Int) {
        require(value.isNotBlank() && value.length <= max && value.matches(Regex("[A-Za-z0-9_.:-]+")))
    }

    companion object {
        private const val DB_NAME = "tesltec_tool_audit.db"
        private const val DB_VERSION = 1
    }
}
