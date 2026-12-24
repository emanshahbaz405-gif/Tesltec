package ai.tesltec.app.memory

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.memory.MemoryRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncryptedProjectMemoryStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var store: EncryptedProjectMemoryStore? = null

    @Before
    fun cleanDatabase() {
        context.deleteDatabase("tesltec_memory.db")
    }

    @After
    fun closeStore() {
        store?.close()
        store = null
    }

    @Test
    fun projectAndGlobalMemoriesRemainStrictlyIsolated() {
        val db = EncryptedProjectMemoryStore(context)
        store = db
        db.save(MemoryRecord("alpha_note", "project_alpha", "user_note", "alpha secret"))
        db.save(MemoryRecord("beta_note", "project_beta", "user_note", "beta secret"))
        db.save(MemoryRecord("global_note", null, "user_note", "global secret"))

        assertEquals(listOf("alpha secret"), db.listProject("project_alpha").map { it.content })
        assertEquals(listOf("beta secret"), db.listProject("project_beta").map { it.content })
        assertEquals(listOf("global secret"), db.listGlobal().map { it.content })
        assertTrue(db.listProject("project_alpha").none { it.content.contains("beta") })
        assertFalse(db.delete("alpha_note", "project_beta"))
        assertTrue(db.listProject("project_alpha").any { it.id == "alpha_note" })

        assertThrows(IllegalArgumentException::class.java) {
            db.save(MemoryRecord("alpha_note", "project_beta", "user_note", "attempted overwrite"))
        }
        assertEquals("alpha secret", db.listProject("project_alpha").single().content)
    }

    @Test
    fun authenticatedEncryptionRejectsProjectIdTampering() {
        val db = EncryptedProjectMemoryStore(context)
        store = db
        db.save(MemoryRecord("bound_note", "project_alpha", "user_note", "bound to alpha"))

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_memory.db").absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        raw.execSQL("UPDATE memories SET project_id = ? WHERE id = ?", arrayOf("project_beta", "bound_note"))
        raw.close()

        assertThrows(Exception::class.java) {
            db.listProject("project_beta")
        }
    }

    @Test
    fun versionOneDatabaseMigratesToLatestWithoutLosingEncryptedRecords() {
        val original = EncryptedProjectMemoryStore(context)
        original.save(
            MemoryRecord(
                id = "legacy_note",
                projectId = "project_legacy",
                category = "user_note",
                content = "legacy encrypted content",
                sensitivity = "private",
                createdAt = 123_456L
            )
        )
        original.close()

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_memory.db").absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        raw.beginTransaction()
        try {
            raw.execSQL("ALTER TABLE memories RENAME TO memories_v2")
            raw.execSQL(
                """CREATE TABLE memories (
                    id TEXT PRIMARY KEY NOT NULL,
                    project_id TEXT,
                    category TEXT NOT NULL,
                    sensitivity TEXT NOT NULL,
                    payload BLOB NOT NULL,
                    created_at INTEGER NOT NULL
                )""".trimIndent()
            )
            raw.execSQL(
                """INSERT INTO memories(id, project_id, category, sensitivity, payload, created_at)
                   SELECT id, project_id, category, sensitivity, payload, created_at FROM memories_v2""".trimIndent()
            )
            raw.execSQL("DROP TABLE memories_v2")
            raw.execSQL("CREATE INDEX memories_project_created ON memories(project_id, created_at DESC)")
            raw.execSQL("CREATE INDEX memories_category ON memories(category)")
            raw.version = 1
            raw.setTransactionSuccessful()
        } finally {
            raw.endTransaction()
            raw.close()
        }

        val migrated = EncryptedProjectMemoryStore(context)
        store = migrated
        val restored = migrated.listProject("project_legacy").single()
        assertEquals("legacy encrypted content", restored.content)
        assertEquals(123_456L, restored.createdAt)
        assertEquals(2, restored.priority)
        assertEquals(123_456L, restored.updatedAt)
        assertEquals(null, restored.expiresAt)

        val schemaVersion = migrated.readableDatabase.version
        assertEquals(4, schemaVersion)
        val indexExists = migrated.readableDatabase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND name = ?",
            arrayOf("memories_project_expiry_priority")
        ).use { it.moveToFirst() }
        assertTrue(indexExists)
    }

    @Test
    fun assistantMemoryIsVisibleOnlyToItsOwnerAndSharedProjectNotes() {
        val db = EncryptedProjectMemoryStore(context)
        store = db
        db.save(MemoryRecord("shared", "project_alpha", "user_note", "shared context"))
        db.save(MemoryRecord("coding", "project_alpha", "user_note", "coding-only context", assistantId = "coding"))
        db.save(MemoryRecord("engineering", "project_alpha", "user_note", "engineering-only context", assistantId = "engineering"))
        assertEquals(setOf("shared context", "coding-only context"),
            db.listForAssistant("project_alpha", "coding").map { it.content }.toSet())
        assertEquals(setOf("shared context", "engineering-only context"),
            db.listForAssistant("project_alpha", "engineering").map { it.content }.toSet())
        assertEquals(3, db.listProject("project_alpha").size)
    }

    @Test
    fun assistantIdTamperingIsRejectedByAuthenticatedEncryption() {
        val db = EncryptedProjectMemoryStore(context)
        store = db
        db.save(MemoryRecord("owner_bound", "project_alpha", "user_note", "private to coding", assistantId = "coding"))
        val raw = SQLiteDatabase.openDatabase(context.getDatabasePath("tesltec_memory.db").absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        raw.execSQL("UPDATE memories SET assistant_id = ? WHERE id = ?", arrayOf("engineering", "owner_bound"))
        raw.close()
        assertThrows(Exception::class.java) { db.listForAssistant("project_alpha", "engineering") }
    }

    @Test
    fun expiredRecordsAreExcludedAndCanBePurged() {
        val db = EncryptedProjectMemoryStore(context)
        store = db
        db.save(MemoryRecord("active_note", "project_alpha", "user_note", "active", expiresAt = 9_999_999_999_999L))
        db.save(MemoryRecord("expired_note", "project_alpha", "user_note", "expired", expiresAt = 1L))

        assertEquals(listOf("active_note"), db.listProject("project_alpha").map { it.id })
        assertEquals(1, db.deleteExpired(now = 2L))
        assertEquals(listOf("active_note"), db.listProject("project_alpha").map { it.id })
    }
}
