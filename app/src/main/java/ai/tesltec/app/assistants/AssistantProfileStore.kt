package ai.tesltec.app.assistants

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class AssistantProfileRecord(
    val id: String,
    val title: String,
    val systemPrompt: String,
    val isBuiltIn: Boolean
)

class AssistantProfileStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "tesltec_assistants.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE assistants (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                system_prompt TEXT NOT NULL,
                is_builtin INTEGER NOT NULL
            )""".trimIndent()
        )
        builtIns().forEach { profile ->
            db.insertOrThrow("assistants", null, ContentValues().apply {
                put("id", profile.id); put("title", profile.title)
                put("system_prompt", profile.systemPrompt); put("is_builtin", 1)
            })
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت فهرست دستیارها باید صریح باشد.")
    }

    @Synchronized
    fun list(): List<AssistantProfileRecord> {
        val result = mutableListOf<AssistantProfileRecord>()
        readableDatabase.query("assistants", arrayOf("id", "title", "system_prompt", "is_builtin"),
            null, null, null, null, "is_builtin DESC, title COLLATE NOCASE ASC").use { cursor ->
            while (cursor.moveToNext()) result += AssistantProfileRecord(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getInt(3) == 1
            )
        }
        return result
    }

    @Synchronized
    fun saveCustom(id: String, title: String, systemPrompt: String) {
        require(id.matches(Regex("custom_[A-Za-z0-9_-]{1,48}"))) { "شناسه دستیار سفارشی نامعتبر است." }
        require(title.isNotBlank() && title.length <= 60)
        require(systemPrompt.isNotBlank() && systemPrompt.length <= 8000)
        writableDatabase.insertWithOnConflict("assistants", null, ContentValues().apply {
            put("id", id); put("title", title.trim()); put("system_prompt", systemPrompt.trim()); put("is_builtin", 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun deleteCustom(id: String): Boolean {
        require(id.startsWith("custom_"))
        return writableDatabase.delete("assistants", "id = ? AND is_builtin = 0", arrayOf(id)) > 0
    }

    companion object {
        private fun builtIns() = listOf(
            AssistantProfileRecord("general", "عمومی", "You are Tesltec, a helpful Persian-first personal assistant. Be accurate and clearly state uncertainty.", true),
            AssistantProfileRecord("ilianalift", "ایلیانا لیفت", "You are the IlianaLift business assistant. Help with elevator business operations, customer communication, quotations and company workflows. Never invent prices or specifications.", true),
            AssistantProfileRecord("coding", "برنامه‌نویسی", "You are a senior software engineering assistant. Preserve existing architecture and never claim code was tested unless it was.", true),
            AssistantProfileRecord("engineering", "مهندسی آسانسور", "You are an elevator engineering assistant. Distinguish verified calculations from estimates and require applicable standards and project data.", true)
        )
    }
}
