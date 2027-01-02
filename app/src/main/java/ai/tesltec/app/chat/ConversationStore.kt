package ai.tesltec.app.chat

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

class ConversationStore internal constructor(
    context: Context,
    dbName: String = DB_NAME,
    private val keyAlias: String = KEY_ALIAS,
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) { createSchema(db) }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 1 && newVersion == 2) migrateLegacyMessages(db)
        else error("مسیر مهاجرت پایگاه داده گفتگو برای این نسخه تعریف نشده است.")
    }

    @Synchronized
    fun createConversation(title: String, assistantId: String, projectId: String): String {
        validateProject(projectId)
        validateAssistant(assistantId)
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
    fun addMessage(
        conversationId: String, projectId: String, assistantId: String, role: String, content: String
    ) {
        require(conversationId.isNotBlank())
        validateProject(projectId); validateAssistant(assistantId)
        require(role in setOf("user", "assistant", "system"))
        require(content.isNotBlank() && content.length <= MAX_MESSAGE_CHARS)
        val db = writableDatabase
        db.beginTransaction()
        try {
            verifyConversationScope(db, conversationId, projectId, assistantId)
            val now = System.currentTimeMillis()
            val messageId = UUID.randomUUID().toString()
            val encrypted = encryptMessage(
                messageId, conversationId, projectId, assistantId, role, content,
                encryptionKeyForWrite(db)
            )
            db.insertOrThrow("chat_messages", null, ContentValues().apply {
                put("id", messageId); put("conversation_id", conversationId)
                put("role", role); put("content", encrypted); put("created_at", now)
            })
            val updated = db.update(
                "conversations", ContentValues().apply { put("updated_at", now) },
                "id = ? AND project_id = ? AND assistant_id = ?",
                arrayOf(conversationId, projectId, assistantId)
            )
            check(updated == 1) { "مالکیت گفتگو هنگام ذخیره تغییر کرد." }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Synchronized
    fun listConversations(projectId: String, limit: Int = 50): List<ConversationSummary> {
        validateProject(projectId); require(limit in 1..100)
        val rows = mutableListOf<ConversationSummary>()
        readableDatabase.query(
            "conversations", arrayOf("id", "title", "assistant_id", "project_id", "updated_at"),
            "project_id = ?", arrayOf(projectId), null, null, "updated_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) rows += ConversationSummary(
                cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getLong(4)
            )
        }
        return rows
    }

    @Synchronized
    fun getMessages(
        conversationId: String, projectId: String, assistantId: String, limit: Int = 200
    ): List<StoredChatMessage> {
        require(conversationId.isNotBlank())
        validateProject(projectId); validateAssistant(assistantId); require(limit in 1..500)
        val db = readableDatabase
        verifyConversationScope(db, conversationId, projectId, assistantId)
        val rows = mutableListOf<StoredChatMessage>()
        db.query(
            "chat_messages", arrayOf("id", "conversation_id", "role", "content", "created_at"),
            "conversation_id = ?", arrayOf(conversationId), null, null, "created_at ASC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val key = existingKeyOrNull()
                    ?: error("کلید رمزنگاری تاریخچه وجود ندارد؛ برای جلوگیری از از دست رفتن داده کلید تازه ساخته نشد.")
                val id = cursor.getString(0)
                val storedConversationId = cursor.getString(1)
                val role = cursor.getString(2)
                val content = decryptMessage(
                    id, storedConversationId, projectId, assistantId, role, cursor.getBlob(3), key
                )
                rows += StoredChatMessage(id, storedConversationId, role, content, cursor.getLong(4))
            }
        }
        return rows
    }

    @Synchronized
    fun deleteConversation(id: String, projectId: String): Boolean {
        validateProject(projectId)
        return writableDatabase.delete(
            "conversations", "id = ? AND project_id = ?", arrayOf(id, projectId)
        ) > 0
    }

    private fun verifyConversationScope(
        db: SQLiteDatabase, conversationId: String, projectId: String, assistantId: String
    ) {
        val exists = db.query(
            "conversations", arrayOf("id"),
            "id = ? AND project_id = ? AND assistant_id = ?",
            arrayOf(conversationId, projectId, assistantId), null, null, null, "1"
        ).use { it.moveToFirst() }
        check(exists) { "گفتگو به پروژه یا دستیار فعال تعلق ندارد." }
    }

    private fun encryptMessage(
        id: String, conversationId: String, projectId: String, assistantId: String,
        role: String, plain: String, key: SecretKey
    ): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aadV2(id, conversationId, projectId, assistantId, role))
        return cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    private fun decryptMessage(
        id: String, conversationId: String, projectId: String, assistantId: String,
        role: String, payload: ByteArray, key: SecretKey
    ): String {
        require(payload.size > GCM_IV_BYTES) { "پیام رمز‌شده نامعتبر است." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(128, payload.copyOfRange(0, GCM_IV_BYTES))
        )
        cipher.updateAAD(aadV2(id, conversationId, projectId, assistantId, role))
        return String(
            cipher.doFinal(payload.copyOfRange(GCM_IV_BYTES, payload.size)), Charsets.UTF_8
        )
    }

    private fun decryptLegacyMessage(
        id: String, conversationId: String, role: String, payload: ByteArray, key: SecretKey
    ): String {
        require(payload.size > GCM_IV_BYTES) { "پیام رمز‌شده قدیمی نامعتبر است." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(128, payload.copyOfRange(0, GCM_IV_BYTES))
        )
        cipher.updateAAD("$id|$conversationId|$role".toByteArray(Charsets.UTF_8))
        return String(
            cipher.doFinal(payload.copyOfRange(GCM_IV_BYTES, payload.size)), Charsets.UTF_8
        )
    }

    /** onUpgrade is run transactionally by SQLiteOpenHelper; a failed row aborts all rewrites. */
    private fun migrateLegacyMessages(db: SQLiteDatabase) {
        data class LegacyRow(
            val id: String, val conversationId: String, val projectId: String,
            val assistantId: String, val role: String, val payload: ByteArray
        )
        val rows = mutableListOf<LegacyRow>()
        db.rawQuery(
            """SELECT m.id, m.conversation_id, c.project_id, c.assistant_id, m.role, m.content
               FROM chat_messages m JOIN conversations c ON c.id = m.conversation_id
               ORDER BY m.created_at ASC""".trimIndent(), null
        ).use { cursor ->
            while (cursor.moveToNext()) rows += LegacyRow(
                cursor.getString(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getString(4), cursor.getBlob(5)
            )
        }
        if (rows.isEmpty()) return
        val key = existingKeyOrNull()
            ?: error("کلید قدیمی تاریخچه وجود ندارد؛ مهاجرت متوقف شد و داده‌ها دست‌نخورده باقی ماندند.")
        rows.forEach { row ->
            validateProject(row.projectId); validateAssistant(row.assistantId)
            val plain = decryptLegacyMessage(row.id, row.conversationId, row.role, row.payload, key)
            val encrypted = encryptMessage(
                row.id, row.conversationId, row.projectId, row.assistantId, row.role, plain, key
            )
            val count = db.update(
                "chat_messages", ContentValues().apply { put("content", encrypted) },
                "id = ? AND conversation_id = ?", arrayOf(row.id, row.conversationId)
            )
            check(count == 1) { "پیام هنگام مهاجرت تغییر کرد؛ تراکنش بازگردانی می‌شود." }
        }
    }

    private fun aadV2(
        id: String, conversationId: String, projectId: String, assistantId: String, role: String
    ) = "v2|$id|$conversationId|$projectId|$assistantId|$role".toByteArray(Charsets.UTF_8)

    private fun existingKeyOrNull(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey(keyAlias, null) as? SecretKey
    }

    private fun encryptionKeyForWrite(db: SQLiteDatabase): SecretKey {
        existingKeyOrNull()?.let { return it }
        val hasMessages = db.rawQuery("SELECT EXISTS(SELECT 1 FROM chat_messages)", null)
            .use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) == 1 }
        check(!hasMessages) {
            "کلید رمزنگاری تاریخچه وجود ندارد؛ کلید تازه ساخته نشد تا پیام‌های قبلی حفظ شوند."
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()
        )
        return generator.generateKey()
    }

    private fun validateProject(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
    }

    private fun validateAssistant(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "شناسه دستیار نامعتبر است." }
    }

    companion object {
        private const val DB_NAME = "tesltec_conversations.db"
        private const val DB_VERSION = 2
        private const val KEY_ALIAS = "tesltec.conversations.v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val MAX_MESSAGE_CHARS = 200_000

        private fun createSchema(db: SQLiteDatabase) {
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
                    content BLOB NOT NULL,
                    created_at INTEGER NOT NULL
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX conversations_project_updated ON conversations(project_id, updated_at DESC)")
            db.execSQL("CREATE INDEX messages_conversation_created ON chat_messages(conversation_id, created_at ASC)")
        }
    }
}
