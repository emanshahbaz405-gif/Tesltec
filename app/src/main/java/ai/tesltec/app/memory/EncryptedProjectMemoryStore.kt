package ai.tesltec.app.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ai.tesltec.core.memory.MemoryRecord
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/** Project-isolated memory database with authenticated encryption of each memory payload. */
class EncryptedProjectMemoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE memories (
                id TEXT PRIMARY KEY NOT NULL,
                project_id TEXT,
                assistant_id TEXT,
                category TEXT NOT NULL,
                sensitivity TEXT NOT NULL,
                payload BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                priority INTEGER NOT NULL DEFAULT 2,
                updated_at INTEGER NOT NULL DEFAULT 0,
                expires_at INTEGER
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX memories_project_priority ON memories(project_id, priority, updated_at DESC)")
        db.execSQL("CREATE INDEX memories_category ON memories(category)")
        db.execSQL("CREATE INDEX memories_project_assistant ON memories(project_id, assistant_id, priority, updated_at DESC)")
        db.execSQL("CREATE INDEX memories_expiry ON memories(expires_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE memories ADD COLUMN priority INTEGER NOT NULL DEFAULT 2")
            db.execSQL("ALTER TABLE memories ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memories ADD COLUMN expires_at INTEGER")
            db.execSQL("UPDATE memories SET updated_at = created_at WHERE updated_at = 0")
            db.execSQL("DROP INDEX IF EXISTS memories_project_created")
            db.execSQL("CREATE INDEX IF NOT EXISTS memories_project_priority ON memories(project_id, priority, updated_at DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS memories_expiry ON memories(expires_at)")
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE INDEX IF NOT EXISTS memories_project_expiry_priority ON memories(project_id, expires_at, priority, updated_at DESC)")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE memories ADD COLUMN assistant_id TEXT")
            val rows = mutableListOf<Triple<String, ByteArray, ByteArray>>()
            db.query("memories", arrayOf("id", "project_id", "category", "sensitivity", "payload"),
                null, null, null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val projectId = if (cursor.isNull(1)) null else cursor.getString(1)
                    val category = cursor.getString(2)
                    val sensitivity = cursor.getString(3)
                    val payload = cursor.getBlob(4)
                    val plain = try {
                        decrypt(payload, legacyAssociatedData(id, projectId, category, sensitivity))
                    } catch (_: Exception) {
                        // Also accepts an interrupted/test downgrade carrying the current shared AAD.
                        decrypt(payload, associatedData(id, projectId, null, category, sensitivity))
                    }
                    rows += Triple(id, plain, associatedData(id, projectId, null, category, sensitivity))
                }
            }
            rows.forEach { (id, plain, aad) ->
                db.update("memories", ContentValues().apply { put("payload", encrypt(plain, aad)) }, "id = ?", arrayOf(id))
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS memories_project_assistant ON memories(project_id, assistant_id, priority, updated_at DESC)")
        }
    }

    @Synchronized
    fun save(record: MemoryRecord) {
        validate(record)
        val now = System.currentTimeMillis()
        val existing = readableDatabase.query(
            "memories", arrayOf("project_id", "created_at"), "id = ?", arrayOf(record.id),
            null, null, null, "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val existingProject = if (cursor.isNull(0)) null else cursor.getString(0)
                require(existingProject == record.projectId) {
                    "شناسه این یادداشت متعلق به پروژه دیگری است و قابل جایگزینی نیست."
                }
                cursor.getLong(1)
            }
        }
        val createdAt = record.createdAt.takeIf { it > 0L } ?: existing ?: now
        val aad = associatedData(record.id, record.projectId, record.assistantId, record.category, record.sensitivity)
        val encrypted = encrypt(record.content.toByteArray(Charsets.UTF_8), aad)
        val values = ContentValues().apply {
            put("id", record.id)
            if (record.projectId == null) putNull("project_id") else put("project_id", record.projectId)
            if (record.assistantId == null) putNull("assistant_id") else put("assistant_id", record.assistantId)
            put("category", record.category)
            put("sensitivity", record.sensitivity)
            put("payload", encrypted)
            put("created_at", createdAt)
            put("priority", record.priority)
            put("updated_at", now)
            record.expiresAt?.let { put("expires_at", it) } ?: putNull("expires_at")
        }
        writableDatabase.insertWithOnConflict("memories", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun listProject(projectId: String, limit: Int = DEFAULT_LIMIT): List<MemoryRecord> {
        validateProjectId(projectId)
        return readScoped("project_id = ?", arrayOf(projectId), limit)
    }

    @Synchronized
    fun listGlobal(limit: Int = DEFAULT_LIMIT): List<MemoryRecord> =
        readScoped("project_id IS NULL", emptyArray(), limit)

    /** Shared project notes plus notes owned by this exact specialist. */
    @Synchronized
    fun listForAssistant(projectId: String, assistantId: String, limit: Int = DEFAULT_LIMIT): List<MemoryRecord> {
        validateProjectId(projectId)
        validateAssistantId(assistantId)
        return readScoped(
            "project_id = ? AND (assistant_id IS NULL OR assistant_id = ?)",
            arrayOf(projectId, assistantId), limit,
            "assistant_id IS NULL ASC, priority ASC, updated_at DESC"
        )
    }

    @Synchronized
    fun delete(id: String, projectId: String?): Boolean {
        require(id.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) { "شناسه حافظه نامعتبر است." }
        val where = if (projectId == null) "id = ? AND project_id IS NULL" else {
            validateProjectId(projectId)
            "id = ? AND project_id = ?"
        }
        val args = if (projectId == null) arrayOf(id) else arrayOf(id, projectId)
        return writableDatabase.delete("memories", where, args) > 0
    }

    @Synchronized
    fun deleteProject(projectId: String): Int {
        validateProjectId(projectId)
        return writableDatabase.delete("memories", "project_id = ?", arrayOf(projectId))
    }

    @Synchronized
    fun deleteExpired(now: Long = System.currentTimeMillis()): Int =
        writableDatabase.delete("memories", "expires_at IS NOT NULL AND expires_at <= ?", arrayOf(now.toString()))

    private fun readScoped(
        where: String, args: Array<String>, limit: Int,
        orderBy: String = "priority ASC, updated_at DESC"
    ): List<MemoryRecord> {
        require(limit in 1..MAX_LIMIT) { "محدوده تعداد نتایج معتبر نیست." }
        val scopedWhere = "($where) AND (expires_at IS NULL OR expires_at > ?)"
        val scopedArgs = args + System.currentTimeMillis().toString()
        val result = mutableListOf<MemoryRecord>()
        readableDatabase.query(
            "memories",
            arrayOf("id", "project_id", "assistant_id", "category", "sensitivity", "payload", "priority", "created_at", "updated_at", "expires_at"),
            scopedWhere, scopedArgs, null, null, orderBy, limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val projectId = if (cursor.isNull(1)) null else cursor.getString(1)
                val assistantId = if (cursor.isNull(2)) null else cursor.getString(2)
                val category = cursor.getString(3)
                val sensitivity = cursor.getString(4)
                val payload = cursor.getBlob(5)
                val aad = associatedData(id, projectId, assistantId, category, sensitivity)
                val content = String(decrypt(payload, aad), Charsets.UTF_8)
                result += MemoryRecord(
                    id = id, projectId = projectId, category = category, content = content,
                    sensitivity = sensitivity, priority = cursor.getInt(6),
                    createdAt = cursor.getLong(7), updatedAt = cursor.getLong(8),
                    expiresAt = if (cursor.isNull(9)) null else cursor.getLong(9),
                    assistantId = assistantId
                )
            }
        }
        return result
    }

    private fun validate(record: MemoryRecord) {
        require(record.id.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) { "شناسه حافظه نامعتبر است." }
        record.projectId?.let(::validateProjectId)
        record.assistantId?.let(::validateAssistantId)
        require(record.category.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "دسته حافظه نامعتبر است." }
        require(record.sensitivity in setOf("private", "sensitive", "normal")) { "سطح محرمانگی نامعتبر است." }
        require(record.priority in 1..5) { "اولویت حافظه باید بین ۱ تا ۵ باشد." }
        require(record.content.isNotBlank() && record.content.length <= MAX_CONTENT_CHARS) { "متن حافظه معتبر نیست." }
        val expiry = record.expiresAt
        require(expiry == null || expiry > 0L) { "زمان انقضای حافظه نامعتبر است." }
    }

    private fun validateProjectId(projectId: String) {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
    }

    private fun validateAssistantId(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_.-]{1,80}"))) { "شناسه دستیار نامعتبر است." }
    }

    private fun legacyAssociatedData(id: String, projectId: String?, category: String, sensitivity: String) =
        listOf(id, projectId ?: "GLOBAL", category, sensitivity).joinToString("|").toByteArray(Charsets.UTF_8)

    private fun associatedData(id: String, projectId: String?, assistantId: String?, category: String, sensitivity: String) =
        listOf(id, projectId ?: "GLOBAL", assistantId ?: "SHARED", category, sensitivity)
            .joinToString("|").toByteArray(Charsets.UTF_8)

    private fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, memoryKey())
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(payload: ByteArray, aad: ByteArray): ByteArray {
        require(payload.size > IV_BYTES) { "داده حافظه رمز‌شده نامعتبر است." }
        val iv = payload.copyOfRange(0, IV_BYTES)
        val cipherText = payload.copyOfRange(IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, memoryKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(cipherText)
    }

    private fun memoryKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        check(!hasStoredRecords()) {
            "کلید رمزنگاری حافظه در Android Keystore موجود نیست؛ رکوردهای رمز‌شده حفظ شده‌اند و برای جلوگیری از بازنویسی، ذخیره‌سازی متوقف شد."
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }


    private fun hasStoredRecords(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM memories LIMIT 1", null).use { it.moveToFirst() }

    companion object {
        private const val DATABASE_NAME = "tesltec_memory.db"
        private const val DATABASE_VERSION = 4
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "tesltec.memory.payload.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val MAX_CONTENT_CHARS = 32_000
        private const val DEFAULT_LIMIT = 50
        private const val MAX_LIMIT = 200
    }
}
