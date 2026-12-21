package ai.tesltec.app.memory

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
import android.content.ContentValues

/** Project-isolated memory database with authenticated encryption of each memory payload. */
class EncryptedProjectMemoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE memories (
                id TEXT PRIMARY KEY NOT NULL,
                project_id TEXT,
                category TEXT NOT NULL,
                sensitivity TEXT NOT NULL,
                payload BLOB NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX memories_project_created ON memories(project_id, created_at DESC)")
        db.execSQL("CREATE INDEX memories_category ON memories(category)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Migrations must be explicit; never silently drop personal memory.
        if (oldVersion < 2) error("نیاز به مهاجرت پایگاه داده حافظه است.")
    }

    @Synchronized
    fun save(record: MemoryRecord) {
        validate(record)
        val now = System.currentTimeMillis()
        val aad = associatedData(record.id, record.projectId, record.category, record.sensitivity)
        val encrypted = encrypt(record.content.toByteArray(Charsets.UTF_8), aad)
        val values = ContentValues().apply {
            put("id", record.id)
            if (record.projectId == null) putNull("project_id") else put("project_id", record.projectId)
            put("category", record.category)
            put("sensitivity", record.sensitivity)
            put("payload", encrypted)
            put("created_at", now)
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

    private fun readScoped(where: String, args: Array<String>, limit: Int): List<MemoryRecord> {
        require(limit in 1..MAX_LIMIT) { "محدوده تعداد نتایج معتبر نیست." }
        val result = mutableListOf<MemoryRecord>()
        readableDatabase.query(
            "memories",
            arrayOf("id", "project_id", "category", "sensitivity", "payload"),
            where,
            args,
            null,
            null,
            "created_at DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val projectId = if (cursor.isNull(1)) null else cursor.getString(1)
                val category = cursor.getString(2)
                val sensitivity = cursor.getString(3)
                val payload = cursor.getBlob(4)
                val aad = associatedData(id, projectId, category, sensitivity)
                val content = String(decrypt(payload, aad), Charsets.UTF_8)
                result += MemoryRecord(id, projectId, category, content, sensitivity)
            }
        }
        return result
    }

    private fun validate(record: MemoryRecord) {
        require(record.id.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) { "شناسه حافظه نامعتبر است." }
        record.projectId?.let(::validateProjectId)
        require(record.category.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "دسته حافظه نامعتبر است." }
        require(record.sensitivity in setOf("private", "sensitive", "normal")) { "سطح محرمانگی نامعتبر است." }
        require(record.content.isNotBlank() && record.content.length <= MAX_CONTENT_CHARS) { "متن حافظه معتبر نیست." }
    }

    private fun validateProjectId(projectId: String) {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
    }

    private fun associatedData(id: String, projectId: String?, category: String, sensitivity: String) =
        listOf(id, projectId ?: "GLOBAL", category, sensitivity).joinToString("|").toByteArray(Charsets.UTF_8)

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

    companion object {
        private const val DATABASE_NAME = "tesltec_memory.db"
        private const val DATABASE_VERSION = 1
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
