package ai.tesltec.app.tasks

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

enum class TesltecTaskStatus { TODO, IN_PROGRESS, DONE, CANCELLED }

data class TesltecTask(
    val id: String,
    val projectId: String,
    val title: String,
    val description: String,
    val status: TesltecTaskStatus,
    val priority: Int,
    val createdAt: Long,
    val updatedAt: Long
)

class TaskStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "tesltec_tasks.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL,
                project_id TEXT NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                status TEXT NOT NULL,
                priority INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX tasks_project_status ON tasks(project_id, status, updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("مهاجرت وظایف باید صریح باشد.")
    }

    @Synchronized
    fun create(projectId: String, title: String, description: String = "", priority: Int = 2): String {
        validateProject(projectId)
        require(title.isNotBlank() && title.length <= 160)
        require(description.length <= 8000 && priority in 1..3)
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        writableDatabase.insertOrThrow("tasks", null, ContentValues().apply {
            put("id", id); put("project_id", projectId); put("title", title.trim())
            put("description", description); put("status", TesltecTaskStatus.TODO.name)
            put("priority", priority); put("created_at", now); put("updated_at", now)
        })
        return id
    }

    @Synchronized
    fun list(projectId: String, status: TesltecTaskStatus? = null, limit: Int = 100): List<TesltecTask> {
        validateProject(projectId)
        require(limit in 1..200)
        val where = if (status == null) "project_id = ?" else "project_id = ? AND status = ?"
        val args = if (status == null) arrayOf(projectId) else arrayOf(projectId, status.name)
        val result = mutableListOf<TesltecTask>()
        readableDatabase.query("tasks",
            arrayOf("id", "project_id", "title", "description", "status", "priority", "created_at", "updated_at"),
            where, args, null, null, "priority ASC, updated_at DESC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) result += TesltecTask(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                TesltecTaskStatus.valueOf(cursor.getString(4)), cursor.getInt(5), cursor.getLong(6), cursor.getLong(7)
            )
        }
        return result
    }

    @Synchronized
    fun transition(id: String, projectId: String, next: TesltecTaskStatus): Boolean {
        validateProject(projectId)
        val current = readableDatabase.query(
            "tasks", arrayOf("status"), "id = ? AND project_id = ?", arrayOf(id, projectId),
            null, null, null, "1"
        ).use { cursor ->
            if (cursor.moveToFirst()) TesltecTaskStatus.valueOf(cursor.getString(0)) else null
        } ?: return false
        val allowed = when (current) {
            TesltecTaskStatus.TODO -> setOf(TesltecTaskStatus.IN_PROGRESS, TesltecTaskStatus.CANCELLED)
            TesltecTaskStatus.IN_PROGRESS -> setOf(TesltecTaskStatus.TODO, TesltecTaskStatus.DONE, TesltecTaskStatus.CANCELLED)
            TesltecTaskStatus.DONE, TesltecTaskStatus.CANCELLED -> setOf(TesltecTaskStatus.TODO)
        }
        require(next in allowed) { "تغییر وضعیت وظیفه مجاز نیست." }
        return writableDatabase.update("tasks", ContentValues().apply {
            put("status", next.name); put("updated_at", System.currentTimeMillis())
        }, "id = ? AND project_id = ?", arrayOf(id, projectId)) > 0
    }

    @Synchronized
    fun delete(id: String, projectId: String): Boolean {
        validateProject(projectId)
        return writableDatabase.delete("tasks", "id = ? AND project_id = ?", arrayOf(id, projectId)) > 0
    }

    private fun validateProject(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
    }
}
