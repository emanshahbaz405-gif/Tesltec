package ai.tesltec.app.runtime

import ai.tesltec.core.knowledge.HybridKnowledgeRanker
import ai.tesltec.core.knowledge.KnowledgeCandidate
import ai.tesltec.core.knowledge.RetrievalMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real Q8_0 E5 JNI acceptance tests; skipped on clean CI images without the 120 MiB model. */
@RunWith(AndroidJUnit4::class)
class E5EmbeddingInstrumentedTest {
    @Test
    fun nativeEncoderProducesNormalizedVectorsAndRetrievesPersianAndEnglish() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = E5ModelRepository(context.filesDir)
        assumeTrue(
            "Verified E5 GGUF is not installed; this test must run on a provisioned device.",
            repository.isModelInstalled()
        )

        val provider = E5TextEmbeddingProvider(repository)
        try {
            val vectors = provider.embed(
                listOf(
                    "query: پایتخت فرانسه کدام شهر است؟",
                    "passage: پاریس پایتخت کشور فرانسه است. The capital city of France is Paris.",
                    "query: Which city is the capital of France?",
                    "passage: توکیو پایتخت ژاپن است. Tokyo is the capital of Japan."
                )
            )
            assertEquals(4, vectors.size)
            vectors.forEach { vector ->
                assertEquals(E5ModelRepository.DIMENSIONS, vector.size)
                val norm = kotlin.math.sqrt(vector.sumOf { it.toDouble() * it.toDouble() })
                assertTrue("L2 norm should be 1.0 but was $norm", kotlin.math.abs(norm - 1.0) < 0.001)
                assertTrue(vector.all { it.isFinite() })
            }

            val candidates = listOf(
                KnowledgeCandidate(
                    "france-capital", "ilianalift", "پایتخت فرانسه",
                    "پاریس پایتخت کشور فرانسه است. The capital city of France is Paris."
                ),
                KnowledgeCandidate(
                    "japan-capital", "ilianalift", "پایتخت ژاپن",
                    "توکیو پایتخت ژاپن است. Tokyo is the capital of Japan."
                ),
                KnowledgeCandidate(
                    "other-project", "tesltec", "Paris",
                    "This belongs to another project and must never be embedded."
                )
            )
            val ranker = HybridKnowledgeRanker(provider)
            val persian = ranker.rank("ilianalift", "پایتخت فرانسه کدام شهر است؟", candidates)
            val english = ranker.rank("ilianalift", "Which city is the capital of France?", candidates)
            assertEquals(RetrievalMode.HYBRID, persian.mode)
            assertEquals(RetrievalMode.HYBRID, english.mode)
            assertEquals("france-capital", persian.items.first().candidate.id)
            assertEquals("france-capital", english.items.first().candidate.id)
            assertTrue((persian.items + english.items).none { it.candidate.projectId != "ilianalift" })
        } finally {
            provider.close()
        }
    }
}
