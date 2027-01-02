package ai.tesltec.app.chat

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(AndroidJUnit4::class)
class ConversationStoreSecurityInstrumentedTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun newStore(): Triple<ConversationStore, String, String> {
        val suffix = System.nanoTime().toString()
        val dbName = "conversation-security-$suffix.db"
        val alias = "tesltec.conversation.test.$suffix"
        context.deleteDatabase(dbName)
        deleteKey(alias)
        return Triple(ConversationStore(context, dbName, alias), dbName, alias)
    }

    @Test
    fun historyReadsAndWritesRequireExactProjectAndAssistant() {
        val (store, dbName, alias) = newStore()
        try {
            val id = store.createConversation("scope", "assistant-a", "project-a")
            store.addMessage(id, "project-a", "assistant-a", "user", "private text")
            assertEquals("private text", store.getMessages(id, "project-a", "assistant-a").single().content)
            assertThrows(IllegalStateException::class.java) { store.getMessages(id, "project-b", "assistant-a") }
            assertThrows(IllegalStateException::class.java) { store.getMessages(id, "project-a", "assistant-b") }
            assertThrows(IllegalStateException::class.java) {
                store.addMessage(id, "project-b", "assistant-a", "user", "cross-project write")
            }
            assertThrows(IllegalStateException::class.java) {
                store.addMessage(id, "project-a", "assistant-b", "user", "cross-assistant write")
            }
        } finally {
            store.close(); context.deleteDatabase(dbName); deleteKey(alias)
        }
    }

    @Test
    fun changingConversationProjectCannotDecryptExistingCiphertext() {
        val (store, dbName, alias) = newStore()
        try {
            val id = store.createConversation("tamper", "assistant-a", "project-a")
            store.addMessage(id, "project-a", "assistant-a", "user", "bound to project-a")
            val changed = store.writableDatabase.update(
                "conversations", ContentValues().apply { put("project_id", "project-b") },
                "id = ?", arrayOf(id)
            )
            assertEquals(1, changed)
            assertThrows(Exception::class.java) { store.getMessages(id, "project-b", "assistant-a") }
        } finally {
            store.close(); context.deleteDatabase(dbName); deleteKey(alias)
        }
    }

    @Test
    fun missingKeystoreKeyNeverCreatesReplacementForExistingHistory() {
        val (store, dbName, alias) = newStore()
        try {
            val id = store.createConversation("key loss", "assistant-a", "project-a")
            store.addMessage(id, "project-a", "assistant-a", "user", "must remain encrypted")
            deleteKey(alias)
            assertThrows(IllegalStateException::class.java) { store.getMessages(id, "project-a", "assistant-a") }
            assertThrows(IllegalStateException::class.java) {
                store.addMessage(id, "project-a", "assistant-a", "user", "must not replace key")
            }
        } finally {
            store.close(); context.deleteDatabase(dbName); deleteKey(alias)
        }
    }

    @Test
    fun versionOneHistoryMigratesUsingLegacyAadAndPreservesContent() {
        val suffix = System.nanoTime().toString()
        val dbName = "conversation-migration-$suffix.db"
        val alias = "tesltec.conversation.migration.$suffix"
        context.deleteDatabase(dbName); deleteKey(alias)
        val key = createKey(alias)
        val messageId = "legacy-message"
        val conversationId = "legacy-conversation"
        val plain = "متن قدیمی باید بدون تغییر باقی بماند"
        val payload = encryptLegacy(messageId, conversationId, "user", plain, key)

        val legacy = LegacyVersionOneDatabase(context, dbName)
        legacy.writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
            put("id", conversationId); put("title", "legacy")
            put("assistant_id", "assistant-a"); put("project_id", "project-a")
            put("created_at", 1L); put("updated_at", 1L)
        })
        legacy.writableDatabase.insertOrThrow("chat_messages", null, ContentValues().apply {
            put("id", messageId); put("conversation_id", conversationId)
            put("role", "user"); put("content", payload); put("created_at", 2L)
        })
        legacy.close()

        val upgraded = ConversationStore(context, dbName, alias)
        try {
            assertEquals(plain, upgraded.getMessages(conversationId, "project-a", "assistant-a").single().content)
            assertEquals(2, upgraded.readableDatabase.version)
        } finally {
            upgraded.close(); context.deleteDatabase(dbName); deleteKey(alias)
        }
    }

    private fun createKey(alias: String): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()
        )
        return generator.generateKey()
    }

    private fun deleteKey(alias: String) {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun encryptLegacy(
        id: String, conversationId: String, role: String, plain: String, key: SecretKey
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD("$id|$conversationId|$role".toByteArray(Charsets.UTF_8))
        return cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    private class LegacyVersionOneDatabase(context: Context, name: String) :
        SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE conversations (
                    id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, assistant_id TEXT NOT NULL,
                    project_id TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
                )""".trimIndent()
            )
            db.execSQL(
                """CREATE TABLE chat_messages (
                    id TEXT PRIMARY KEY NOT NULL,
                    conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                    role TEXT NOT NULL, content BLOB NOT NULL, created_at INTEGER NOT NULL
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX conversations_project_updated ON conversations(project_id, updated_at DESC)")
            db.execSQL("CREATE INDEX messages_conversation_created ON chat_messages(conversation_id, created_at ASC)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("The fixture must remain schema version 1.")
        }
    }
}
