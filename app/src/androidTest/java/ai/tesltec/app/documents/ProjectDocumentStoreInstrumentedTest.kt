package ai.tesltec.app.documents

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class ProjectDocumentStoreInstrumentedTest {
    private lateinit var context: Context
    private lateinit var store: ProjectDocumentStore

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("tesltec_documents.db")
        store = ProjectDocumentStore(context)
    }

    @After fun tearDown() {
        store.close()
        context.deleteDatabase("tesltec_documents.db")
    }

    private fun document(text: String, name: String = "notes.txt"): ImportedTextDocument {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return ImportedTextDocument(name, "text/plain", text, bytes.size, hash)
    }

    @Test fun persistsEncryptedTextAcrossStoreRecreation() {
        val saved = store.save("project_alpha", document("private project notes"))
        store.close()

        store = ProjectDocumentStore(context)
        val restored = store.listProject("project_alpha")

        assertEquals(1, restored.size)
        assertEquals(saved.id, restored.single().id)
        assertEquals("private project notes", restored.single().extractedText)
    }

    @Test fun documentsAreIsolatedBetweenProjects() {
        store.save("project_alpha", document("alpha secret"))
        store.save("project_beta", document("beta secret"))

        assertEquals(listOf("alpha secret"), store.listProject("project_alpha").map { it.extractedText })
        assertEquals(listOf("beta secret"), store.listProject("project_beta").map { it.extractedText })
        assertTrue(store.searchProject("project_alpha", "beta").isEmpty())
    }

    @Test fun relevantSearchRanksMatchingDocumentsAndNeverCrossesProjectBoundary() {
        store.save("project_alpha", document("traction motor and sheave calculation notes"))
        store.save("project_beta", document("traction motor secret for another project"))
        val matches = store.searchRelevantProject("project_alpha", "traction motor", 4)
        assertEquals(1, matches.size)
        assertEquals("traction motor and sheave calculation notes", matches.single().extractedText)
    }

    @Test fun duplicateImportWithinProjectReusesDocumentAndDeleteIsProjectScoped() {
        val first = store.save("project_alpha", document("same content"))
        val duplicate = store.save("project_alpha", document("same content", "renamed.txt"))

        assertEquals(first.id, duplicate.id)
        assertEquals(1, store.listProject("project_alpha").size)
        assertFalse(store.delete(first.id, "project_beta"))
        assertEquals(1, store.listProject("project_alpha").size)
        assertTrue(store.delete(first.id, "project_alpha"))
        assertTrue(store.listProject("project_alpha").isEmpty())
    }
    @Test
    fun missingKeystoreKeyFailsClosedWithoutDeletingEncryptedDocument() {
        store.save("project_alpha", document("encrypted document must remain"))
        store.close()

        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry("tesltec.documents.payload.v1")

        store = ProjectDocumentStore(context)
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            store.listProject("project_alpha")
        }
        val keyStoreAfterFailure = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStoreAfterFailure.containsAlias("tesltec.documents.payload.v1"))

        val raw = android.database.sqlite.SQLiteDatabase.openDatabase(
            context.getDatabasePath("tesltec_documents.db").absolutePath,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY
        )
        val count = raw.rawQuery("SELECT COUNT(*) FROM documents", null)
            .use { cursor -> check(cursor.moveToFirst()); cursor.getInt(0) }
        raw.close()
        assertEquals(1, count)
    }

}
