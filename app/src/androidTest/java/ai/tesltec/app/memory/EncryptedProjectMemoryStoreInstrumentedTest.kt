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

    @Test
    fun versionTwoDatabaseMigratesWithLegacyAuthenticatedPayloadAndSurvivesReopen() {
        assertLegacyMigration(version = 2)
    }

    @Test
    fun versionThreeDatabaseMigratesWithLegacyAuthenticatedPayloadAndSurvivesReopen() {
        assertLegacyMigration(version = 3)
    }

    private fun assertLegacyMigration(version: Int) {
        context.deleteDatabase("tesltec_memory.db")
        val seeded = EncryptedProjectMemoryStore(context)
        seeded.save(
            MemoryRecord(
                id = "legacy_v${version}_note",
                projectId = "project_legacy",
                category = "user_note",
                content = "legacy v${version} authenticated payload",
                sensitivity = "private",
                priority = 3,
                createdAt = 456_789L,
                expiresAt = null
            )
        )
        seeded.close()

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_memory.db").absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        raw.beginTransaction()
        try {
            val row = raw.rawQuery(
                "SELECT id, project_id, category, sensitivity, payload FROM memories WHERE id = ?",
                arrayOf("legacy_v${version}_note")
            ).use { cursor ->
                check(cursor.moveToFirst())
                arrayOf(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getBlob(4)
                )
            }
            val id = row[0] as String
            val projectId = row[1] as String
            val category = row[2] as String
            val sensitivity = row[3] as String
            val currentPayload = row[4] as ByteArray
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = keyStore.getKey("tesltec.memory.payload.v1", null) as javax.crypto.SecretKey
            val decrypt = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            decrypt.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                key,
                javax.crypto.spec.GCMParameterSpec(128, currentPayload.copyOfRange(0, 12))
            )
            decrypt.updateAAD("$id|$projectId|SHARED|$category|$sensitivity".toByteArray(Charsets.UTF_8))
            val plain = decrypt.doFinal(currentPayload.copyOfRange(12, currentPayload.size))
            val encrypt = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            encrypt.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
            encrypt.updateAAD("$id|$projectId|$category|$sensitivity".toByteArray(Charsets.UTF_8))
            val legacyPayload = encrypt.iv + encrypt.doFinal(plain)

            raw.execSQL("ALTER TABLE memories RENAME TO memories_current")
            val columns = if (version == 1) {
                """id TEXT PRIMARY KEY NOT NULL, project_id TEXT, category TEXT NOT NULL,
                   sensitivity TEXT NOT NULL, payload BLOB NOT NULL, created_at INTEGER NOT NULL"""
            } else {
                """id TEXT PRIMARY KEY NOT NULL, project_id TEXT, category TEXT NOT NULL,
                   sensitivity TEXT NOT NULL, payload BLOB NOT NULL, created_at INTEGER NOT NULL,
                   priority INTEGER NOT NULL DEFAULT 2, updated_at INTEGER NOT NULL DEFAULT 0,
                   expires_at INTEGER"""
            }
            raw.execSQL("CREATE TABLE memories ($columns)")
            if (version == 1) {
                raw.execSQL(
                    """INSERT INTO memories(id, project_id, category, sensitivity, payload, created_at)
                       SELECT id, project_id, category, sensitivity, payload, created_at FROM memories_current""".trimIndent()
                )
            } else {
                raw.execSQL(
                    """INSERT INTO memories(id, project_id, category, sensitivity, payload, created_at, priority, updated_at, expires_at)
                       SELECT id, project_id, category, sensitivity, payload, created_at, priority, updated_at, expires_at
                       FROM memories_current""".trimIndent()
                )
            }
            raw.execSQL(
                "UPDATE memories SET payload = ? WHERE id = ?",
                arrayOf(legacyPayload, id)
            )
            raw.execSQL("DROP TABLE memories_current")
            if (version == 1) {
                raw.execSQL("CREATE INDEX memories_project_created ON memories(project_id, created_at DESC)")
            } else {
                raw.execSQL("CREATE INDEX memories_project_priority ON memories(project_id, priority, updated_at DESC)")
                raw.execSQL("CREATE INDEX memories_expiry ON memories(expires_at)")
                if (version == 3) {
                    raw.execSQL("CREATE INDEX memories_project_expiry_priority ON memories(project_id, expires_at, priority, updated_at DESC)")
                }
            }
            raw.execSQL("CREATE INDEX memories_category ON memories(category)")
            raw.version = version
            raw.setTransactionSuccessful()
        } finally {
            raw.endTransaction()
            raw.close()
        }

        val migrated = EncryptedProjectMemoryStore(context)
        store = migrated
        val restored = migrated.listProject("project_legacy").single()
        assertEquals("legacy v${version} authenticated payload", restored.content)
        assertEquals(456_789L, restored.createdAt)
        assertEquals(3, restored.priority)
        assertEquals(null, restored.assistantId)
        assertEquals(4, migrated.readableDatabase.version)
        migrated.close()

        val reopened = EncryptedProjectMemoryStore(context)
        store = reopened
        assertEquals(
            "legacy v${version} authenticated payload",
            reopened.listProject("project_legacy").single().content
        )
    }
}
