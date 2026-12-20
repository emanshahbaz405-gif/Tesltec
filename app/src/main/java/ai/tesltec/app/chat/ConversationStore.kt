package ai.tesltec.app.chat

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

data class ConversationSummary(
    val id: String,
    val title: String,
    val assistantId: String,
    val projectId: String,
    val updatedAt: Long,
)

data class StoredChatMessage(
    val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val createdAt: Long,
)

class ConversationStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE conversations (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                assistant_id TEXT NOT NULL,
                project_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL(
            """CREATE TABLE chat_messages (
                id TEXT PRIMARY KEY NOT NULL,
                conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX conversations_project_updated ON conversations(project_id, updated_at DESC)")
        db.execSQL("CREATE INDEX messages_conversation_created ON chat_messages(conversation_id, created_at ASC)")
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت پایگاه داده گفتگو باید به‌صورت صریح انجام شود.")
    }

    @Synchronized
    fun createConversation(title: String, assistantId: String, projectId: String): String {
        validateProject(projectId)
        require(assistantId.matches(Regex("[A-Za-z0-9_.-]{1,64}")))
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
            put("id", id); put("title", title.take(120).ifBlank { "گفتگوی جدید" })
            put("assistant_id", assistantId); put("project_id", projectId)
            put("created_at", now); put("updated_at", now)
        })
        return id
    }

    @Synchronized
    fun addMessage(conversationId: String, role: String, content: String) {
        require(role in setOf("user", "assistant", "system"))
        require(content.isNotBlank() && content.length <= MAX_MESSAGE_CHARS)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val exists = db.query("conversations", arrayOf("id"), "id = ?", arrayOf(conversationId), null, null, null).use { it.moveToFirst() }
            check(exists) { "گفتگو پیدا نشد." }
            val now = System.currentTimeMillis()
            db.insertOrThrow("chat_messages", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString())
                put("conversation_id", conversationId)
                put("role", role)
                put("content", content)
                put("created_at", now)
            })
            db.update("conversations", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(conversationId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun listConversations(projectId: String, limit: Int = 50): List<ConversationSummary> {
        validateProject(projectId)
        require(limit in 1..100)
        val rows = mutableListOf<ConversationSummary>()
        readableDatabase.query(
            "conversations",
            arrayOf("id", "title", "assistant_id", "project_id", "updated_at"),
            "project_id = ?",
            arrayOf(projectId),
            null, null, "updated_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) rows += ConversationSummary(
                cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getLong(4)
            )
        }
        return rows
    }

    @Synchronized
    fun getMessages(conversationId: String, limit: Int = 200): List<StoredChatMessage> {
        require(limit in 1..500)
        val rows = mutableListOf<StoredChatMessage>()
        readableDatabase.query(
            "chat_messages",
            arrayOf("id", "conversation_id", "role", "content", "created_at"),
            "conversation_id = ?",
            arrayOf(conversationId),
            null, null, "created_at ASC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) rows += StoredChatMessage(
                cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getLong(4)
            )
        }
        return rows
    }

    @Synchronized
    fun deleteConversation(id: String, projectId: String): Boolean {
        validateProject(projectId)
        return writableDatabase.delete("conversations", "id = ? AND project_id = ?", arrayOf(id, projectId)) > 0
    }

    private fun validateProject(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
    }

    companion object {
        private const val DB_NAME = "tesltec_conversations.db"
        private const val DB_VERSION = 1
        private const val MAX_MESSAGE_CHARS = 200_000
    }
}
