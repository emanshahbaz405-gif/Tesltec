package ai.tesltec.app.documents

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

data class StoredProjectDocument(
    val id: String,
    val projectId: String,
    val displayName: String,
    val mimeType: String,
    val byteCount: Int,
    val sha256: String,
    val extractedText: String,
    val createdAt: Long
)

/** Project-scoped document metadata and authenticated-encrypted extracted text. */
class ProjectDocumentStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE documents (
            id TEXT PRIMARY KEY NOT NULL,
            project_id TEXT NOT NULL,
            display_name TEXT NOT NULL,
            mime_type TEXT NOT NULL,
            byte_count INTEGER NOT NULL,
            sha256 TEXT NOT NULL,
            extracted_text BLOB NOT NULL,
            created_at INTEGER NOT NULL,
            UNIQUE(project_id, sha256)
        )""".trimIndent())
        db.execSQL("CREATE INDEX documents_project_created ON documents(project_id, created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت پایگاه داده اسناد باید به‌صورت صریح انجام شود.")
    }

    @Synchronized
    fun save(projectId: String, document: ImportedTextDocument): StoredProjectDocument {
        validateProject(projectId)
        require(document.text.isNotBlank() && document.text.length <= MAX_TEXT_CHARS)
        require(document.byteCount in 0..MAX_BYTES)
        require(document.sha256.matches(Regex("[a-f0-9]{64}")))
        val existing = readableDatabase.query(
            "documents", arrayOf("id", "created_at"),
            "project_id = ? AND sha256 = ?", arrayOf(projectId, document.sha256),
            null, null, null, "1"
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) to cursor.getLong(1) else null }
        val id = existing?.first ?: UUID.randomUUID().toString()
        val createdAt = existing?.second ?: System.currentTimeMillis()
        val encrypted = encrypt(document.text.toByteArray(Charsets.UTF_8), aad(id, projectId, document.sha256))
        writableDatabase.insertWithOnConflict("documents", null, ContentValues().apply {
            put("id", id); put("project_id", projectId); put("display_name", document.displayName.take(160))
            put("mime_type", document.mimeType.take(100)); put("byte_count", document.byteCount)
            put("sha256", document.sha256); put("extracted_text", encrypted); put("created_at", createdAt)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        return StoredProjectDocument(id, projectId, document.displayName, document.mimeType,
            document.byteCount, document.sha256, document.text, createdAt)
    }

    @Synchronized
    fun listProject(projectId: String, limit: Int = 100): List<StoredProjectDocument> {
        validateProject(projectId)
        require(limit in 1..200)
        val rows = mutableListOf<StoredProjectDocument>()
        readableDatabase.query("documents",
            arrayOf("id", "project_id", "display_name", "mime_type", "byte_count", "sha256", "extracted_text", "created_at"),
            "project_id = ?", arrayOf(projectId), null, null, "created_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val project = cursor.getString(1)
                val hash = cursor.getString(5)
                val plain = decrypt(cursor.getBlob(6), aad(id, project, hash))
                rows += StoredProjectDocument(id, project, cursor.getString(2), cursor.getString(3),
                    cursor.getInt(4), hash, String(plain, Charsets.UTF_8), cursor.getLong(7))
            }
        }
        return rows
    }

    @Synchronized
    fun searchProject(projectId: String, query: String, limit: Int = 20): List<StoredProjectDocument> {
        validateProject(projectId)
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return listProject(projectId, 200).filter {
            it.displayName.contains(needle, ignoreCase = true) ||
                it.extractedText.contains(needle, ignoreCase = true)
        }.take(limit.coerceIn(1, 100))
    }

    /** Token-ranked document retrieval bounded to this project. */
    @Synchronized
    fun searchRelevantProject(projectId: String, query: String, limit: Int = 4): List<StoredProjectDocument> {
        validateProject(projectId)
        require(limit in 1..20)
        val terms = Regex("[\\p{L}\\p{N}]{2,}").findAll(query.lowercase())
            .map { it.value }.distinct().take(16).toList()
        if (terms.isEmpty()) return emptyList()
        return listProject(projectId, 100).mapNotNull { document ->
            val body = document.extractedText.lowercase()
            val title = document.displayName.lowercase()
            val score = terms.sumOf { term ->
                var count = if (title.contains(term)) 3 else 0
                var from = 0
                var occurrences = 0
                while (occurrences < 4) {
                    val found = body.indexOf(term, from)
                    if (found < 0) break
                    count++
                    occurrences++
                    from = found + term.length
                }
                count
            }
            if (score == 0) null else document to score
        }.sortedWith(compareByDescending<Pair<StoredProjectDocument, Int>> { it.second }
            .thenByDescending { it.first.createdAt })
            .take(limit).map { it.first }
    }

    @Synchronized
    fun delete(id: String, projectId: String): Boolean {
        validateProject(projectId)
        return writableDatabase.delete("documents", "id = ? AND project_id = ?", arrayOf(id, projectId)) > 0
    }

    private fun aad(id: String, projectId: String, hash: String) =
        "$id|$projectId|$hash".toByteArray(Charsets.UTF_8)

    private fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(payload: ByteArray, aad: ByteArray): ByteArray {
        require(payload.size > IV_BYTES) { "متن رمز‌شده سند نامعتبر است." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, payload.copyOfRange(0, IV_BYTES)))
        cipher.updateAAD(aad)
        return cipher.doFinal(payload.copyOfRange(IV_BYTES, payload.size))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        check(!hasStoredDocuments()) {
            "کلید رمزنگاری اسناد در Android Keystore موجود نیست؛ اسناد رمز‌شده حفظ شده‌اند و برای جلوگیری از بازنویسی، ذخیره‌سازی متوقف شد."
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }


    private fun hasStoredDocuments(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM documents LIMIT 1", null).use { it.moveToFirst() }

    private fun validateProject(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
    }

    companion object {
        private const val DATABASE_NAME = "tesltec_documents.db"
        private const val DATABASE_VERSION = 1
        private const val KEY_ALIAS = "tesltec.documents.payload.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val MAX_BYTES = 20 * 1024 * 1024
        private const val MAX_TEXT_CHARS = 2_000_000
    }
}
