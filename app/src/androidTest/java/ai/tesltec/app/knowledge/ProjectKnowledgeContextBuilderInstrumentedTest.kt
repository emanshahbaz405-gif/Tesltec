package ai.tesltec.app.knowledge

import ai.tesltec.app.documents.ImportedTextDocument
import ai.tesltec.app.documents.ProjectDocumentStore
import ai.tesltec.app.memory.EncryptedProjectMemoryStore
import ai.tesltec.core.knowledge.TextEmbeddingProvider
import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import ai.tesltec.core.memory.MemoryRecord
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class ProjectKnowledgeContextBuilderInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var memories: EncryptedProjectMemoryStore
    private lateinit var documents: ProjectDocumentStore

    @Before fun setUp() {
        context.deleteDatabase("tesltec_memory.db")
        context.deleteDatabase("tesltec_documents.db")
        memories = EncryptedProjectMemoryStore(context)
        documents = ProjectDocumentStore(context)
    }

    @After fun tearDown() {
        memories.close()
        documents.close()
    }

    private fun saveDocument(projectId: String, name: String, text: String): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return documents.save(
            projectId,
            ImportedTextDocument(name, "text/plain", text, bytes.size, hash)
        ).id
    }

    @Test fun hybridContextKeepsProjectAndAssistantBoundariesAndTraceableDocumentChunks() = runBlocking {
        memories.save(MemoryRecord(
            "engineering_note", "project_alpha", "design",
            "توان موتور کششی و گشتاور فلکه باید با بار نامی بررسی شود.",
            priority = 1, assistantId = "engineering"
        ))
        memories.save(MemoryRecord(
            "sales_note", "project_alpha", "sales",
            "قیمت فروش و شرایط پرداخت مشتری.",
            priority = 1, assistantId = "sales"
        ))
        memories.save(MemoryRecord(
            "shared_note", "project_alpha", "standard",
            "ظرفیت نامی و توان موتور آسانسور بر اساس جرم بار و گشتاور محاسبه می‌شود.",
            priority = 3
        ))
        memories.save(MemoryRecord(
            "sensitive_note", "project_alpha", "private",
            "محتوای محرمانه نباید وارد زمینه مدل شود.",
            sensitivity = "sensitive", priority = 1, assistantId = "engineering"
        ))

        val longText = ("راهنمای محاسبه موتور کششی و گشتاور فلکه؛ traction motor torque and sheave calculation.\n")
            .repeat(80)
        val sourceId = saveDocument("project_alpha", "traction-manual.txt", longText)
        saveDocument("project_beta", "private.txt", "secret from another project")

        val embeddings = TextEmbeddingProvider { inputs ->
            inputs.map { input ->
                when {
                    input.startsWith("query:") -> floatArrayOf(1f, 0f)
                    input.contains("traction motor") || input.contains("توان موتور") -> floatArrayOf(0.99f, 0.01f)
                    else -> floatArrayOf(0.05f, 0.95f)
                }
            }
        }
        val builder = ProjectKnowledgeContextBuilder(memories, documents, embeddings)
        val structured = builder.buildStructured("project_alpha", "engineering", "توان موتور و گشتاور", true)
        val result = structured.render()
        assertTrue(structured.evidence.any { it.kind == ProjectEvidenceKind.MEMORY })
        assertTrue(structured.evidence.any { it.kind == ProjectEvidenceKind.DOCUMENT })
        assertTrue(structured.evidence.any { it.sourceId == sourceId && it.kind == ProjectEvidenceKind.DOCUMENT })
        assertEquals(structured.evidence.size, structured.evidence.map { it.id }.distinct().size)

        assertTrue(result.contains("بازیابی ترکیبی متنی و برداری"))
        assertTrue(result.contains("engineering_note"))
        assertTrue(result.contains("shared_note"))
        assertFalse(result.contains("sales_note"))
        assertFalse(result.contains("sensitive_note"))
        assertTrue(result.contains(sourceId))
        assertTrue(result.contains("chunk="))
        assertTrue(result.contains("chars="))
        assertFalse(result.contains("secret from another project"))
        assertTrue(result.length <= 25_000)
    }

    @Test fun absentEmbeddingProviderIsReportedAsLexicalFallback() = runBlocking {
        saveDocument("project_alpha", "notes.txt", "محاسبه توان موتور آسانسور")
        val builder = ProjectKnowledgeContextBuilder(memories, documents, null)
        val result = builder.build("project_alpha", "engineering", "توان موتور", false)
        assertTrue(result.contains("بازیابی واژگانی"))
        assertFalse(result.contains("بازیابی ترکیبی متنی و برداری"))
        val unsupported = builder.build("project_alpha", "engineering", "موضوع کاملاً نامرتبط", false)
        assertTrue(unsupported.isEmpty())
    }


    @Test fun installationDateComparisonIsConnectedAndProjectScoped() = runBlocking {
        val sourceId = saveDocument("project_alpha", "installation.txt", "Verified installation date: 2024-01-15.")
        saveDocument("project_beta", "other-project.txt", "Verified installation date: 2024-03-20.")
        val provider = object : ModelProvider {
            override val id = "scripted-date-extractor"
            override suspend fun complete(messages: List<ModelMessage>) =
                ModelMessage("assistant", "2024-01-15")
        }
        val builder = ProjectKnowledgeContextBuilder(memories, documents, null)
        val result = builder.compareInstallationDates(
            "project_alpha", "What is the installation date?", provider
        )
        assertTrue(result!!.contains("decision=AGREEMENT"))
        assertTrue(result.contains(sourceId))
        assertTrue(result.contains("2024-01-15"))
        assertFalse(result.contains("other-project.txt"))
        assertNull(builder.compareInstallationDates("project_alpha", "What is the print date?", provider))
    }

    @Test fun textDeepInsideALongDocumentIsStillRetrieved() = runBlocking {
        val filler = "general maintenance paragraph without the requested value.\n".repeat(900)
        saveDocument("project_alpha", "long.txt", filler + "Governor tripping speed: 1.43 metres per second.")
        val builder = ProjectKnowledgeContextBuilder(memories, documents, null)
        val result = builder.build("project_alpha", "engineering", "governor tripping speed", false)
        assertTrue(result.contains("1.43"))
    }

    @Test fun conflictingDocumentsRemainSeparatelyTraceable() = runBlocking {
        val firstId = saveDocument("project_alpha", "spec-a.txt", "Rated load: 630 kg")
        val secondId = saveDocument("project_alpha", "spec-b.txt", "Rated load: 800 kg")
        val embeddings = TextEmbeddingProvider { inputs ->
            inputs.map { floatArrayOf(1f, 0f) }
        }
        val builder = ProjectKnowledgeContextBuilder(memories, documents, embeddings)
        val result = builder.build("project_alpha", "engineering", "rated load", false)
        assertTrue(result.contains(firstId))
        assertTrue(result.contains(secondId))
        assertTrue(result.contains("630 kg"))
        assertTrue(result.contains("800 kg"))
        assertTrue(result.contains("chars="))
    }
}
