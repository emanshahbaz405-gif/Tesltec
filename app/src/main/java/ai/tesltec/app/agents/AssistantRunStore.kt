package ai.tesltec.app.agents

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

enum class AssistantRunStatus { RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED }

data class AssistantRunRecord(
    val id: String,
    val runId: String,
    val projectId: String,
    val conversationId: String,
    val taskId: String,
    val assistantId: String,
    val startedAt: Long,
    val finishedAt: Long?,
    val status: AssistantRunStatus,
    val output: String?,
    val error: String?
)

/** Project-scoped execution history. Model output is encrypted at rest with Android Keystore AES-GCM. */
class AssistantRunStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE assistant_runs (
                id TEXT PRIMARY KEY NOT NULL,
                run_id TEXT NOT NULL,
                project_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                task_id TEXT NOT NULL,
                assistant_id TEXT NOT NULL,
                started_at INTEGER NOT NULL,
                finished_at INTEGER,
                status TEXT NOT NULL,
                output BLOB,
                error TEXT
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX assistant_runs_project_started ON assistant_runs(project_id, started_at DESC)")
        db.execSQL("CREATE INDEX assistant_runs_group ON assistant_runs(run_id, started_at ASC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت تاریخچه اجرای دستیارها باید صریح باشد.")
    }

    @Synchronized
    fun startStep(
        runId: String,
        projectId: String,
        conversationId: String,
        taskId: String,
        assistantId: String
    ): String {
        validateId(runId, 80); validateId(projectId, 80); validateId(conversationId, 100)
        validateId(taskId, 120); validateId(assistantId, 64)
        val id = UUID.randomUUID().toString()
        writableDatabase.insertOrThrow("assistant_runs", null, ContentValues().apply {
            put("id", id); put("run_id", runId); put("project_id", projectId)
            put("conversation_id", conversationId); put("task_id", taskId)
            put("assistant_id", assistantId); put("started_at", System.currentTimeMillis())
            put("status", AssistantRunStatus.RUNNING.name)
        })
        return id
    }

    @Synchronized
    fun finishStep(id: String, output: String) {
        require(output.length <= MAX_OUTPUT_CHARS)
        val row = findRow(id) ?: error("مرحله اجرای دستیار پیدا نشد.")
        val encrypted = encrypt(id, row.first, output)
        val changed = writableDatabase.update("assistant_runs", ContentValues().apply {
            put("finished_at", System.currentTimeMillis())
            put("status", AssistantRunStatus.SUCCEEDED.name)
            put("output", encrypted)
            putNull("error")
        }, "id = ? AND status = ?", arrayOf(id, AssistantRunStatus.RUNNING.name))
        check(changed == 1) { "وضعیت مرحله اجرا قبلاً تغییر کرده است." }
    }

    @Synchronized
    fun failStep(id: String, status: AssistantRunStatus, message: String) {
        require(status == AssistantRunStatus.FAILED || status == AssistantRunStatus.CANCELLED)
        writableDatabase.update("assistant_runs", ContentValues().apply {
            put("finished_at", System.currentTimeMillis())
            put("status", status.name)
            put("error", message.take(1000))
        }, "id = ? AND status = ?", arrayOf(id, AssistantRunStatus.RUNNING.name))
    }

    /** Marks RUNNING rows left by a previous process as interrupted; safe to call at startup. */
    @Synchronized
    fun recoverInterruptedRuns(): Int {
        return writableDatabase.update(
            "assistant_runs",
            ContentValues().apply {
                put("finished_at", System.currentTimeMillis())
                put("status", AssistantRunStatus.INTERRUPTED.name)
                put("error", "فرایند هنگام اجرای این درخواست متوقف شد؛ متن درخواست برای بازیابی در تاریخچه گفتگو باقی مانده است.")
            },
            "status = ?",
            arrayOf(AssistantRunStatus.RUNNING.name)
        )
    }

    @Synchronized
    fun listProject(projectId: String, limit: Int = 50): List<AssistantRunRecord> {
        validateId(projectId, 80)
        require(limit in 1..200)
        val result = mutableListOf<AssistantRunRecord>()
        readableDatabase.query(
            "assistant_runs",
            arrayOf("id", "run_id", "project_id", "conversation_id", "task_id", "assistant_id",
                "started_at", "finished_at", "status", "output", "error"),
            "project_id = ?", arrayOf(projectId), null, null, "started_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val runId = cursor.getString(1)
                val output = if (cursor.isNull(9)) null else decrypt(id, runId, cursor.getBlob(9))
                result += AssistantRunRecord(
                    id, runId, cursor.getString(2), cursor.getString(3), cursor.getString(4),
                    cursor.getString(5), cursor.getLong(6),
                    if (cursor.isNull(7)) null else cursor.getLong(7),
                    AssistantRunStatus.valueOf(cursor.getString(8)), output,
                    if (cursor.isNull(10)) null else cursor.getString(10)
                )
            }
        }
        return result
    }

    private fun findRow(id: String): Pair<String, String>? =
        readableDatabase.query("assistant_runs", arrayOf("run_id", "project_id"), "id = ?",
            arrayOf(id), null, null, null, "1").use { c ->
            if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
        }

    private fun encrypt(id: String, runId: String, value: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD("$id|$runId".toByteArray(Charsets.UTF_8))
        return cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    private fun decrypt(id: String, runId: String, payload: ByteArray): String {
        require(payload.size > 12) { "خروجی رمز‌شده نامعتبر است." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
        cipher.updateAAD("$id|$runId".toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val hasEncryptedOutputs = readableDatabase.rawQuery(
            "SELECT EXISTS(SELECT 1 FROM assistant_runs WHERE output IS NOT NULL)",
            null
        ).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0) == 1
        }
        check(!hasEncryptedOutputs) {
            "کلید رمزنگاری تاریخچهٔ اجرا وجود ندارد؛ برای جلوگیری از از دست رفتن داده، کلید تازه ساخته نشد."
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun validateId(value: String, max: Int) {
        require(value.isNotBlank() && value.length <= max && value.matches(Regex("[A-Za-z0-9_.:-]+"))) {
            "شناسه تاریخچه اجرا نامعتبر است."
        }
    }

    companion object {
        private const val DB_NAME = "tesltec_assistant_runs.db"
        private const val DB_VERSION = 1
        private const val KEY_ALIAS = "tesltec.assistant.runs.v1"
        private const val MAX_OUTPUT_CHARS = 100_000
    }
}
