package ai.tesltec.core.knowledge

import org.junit.Assert.*
import org.junit.Test

class HybridKnowledgeRankerTest {
    private val candidates = listOf(
        KnowledgeCandidate("elevator", "ilianalift", "موتور آسانسور", "محاسبه توان موتور و گشتاور فلکه کششی"),
        KnowledgeCandidate("invoice", "tesltec", "Invoice workflow", "Create and approve invoices for a customer"),
        KnowledgeCandidate("unrelated", "ilianalift", "رنگ کابین", "انتخاب رنگ و تزئینات کابین"),
    )

    @Test fun lexicalFallbackIsExplicitAndProjectScopedForPersianAndEnglish() {
        val result = HybridKnowledgeRanker().rank("ilianalift", "توان موتور آسانسور", candidates)
        assertEquals(RetrievalMode.LEXICAL_FALLBACK, result.mode)
        assertEquals("elevator", result.items.first().candidate.id)
        assertTrue(result.items.none { it.candidate.projectId != "ilianalift" })
    }

    @Test fun vectorSimilarityCanImproveCrossLanguageSemanticMatch() {
        val provider = TextEmbeddingProvider { texts ->
            texts.map { text ->
                when {
                    text.startsWith("horsepower") || text.startsWith("توان") -> floatArrayOf(1f, 0f)
                    text.contains("توان موتور") -> floatArrayOf(0.98f, 0.02f)
                    text.contains("رنگ") -> floatArrayOf(0f, 1f)
                    else -> floatArrayOf(0.1f, 0.9f)
                }
            }
        }
        val result = HybridKnowledgeRanker(provider).rank(
            "ilianalift", "horsepower of traction machine", candidates
        )
        assertEquals(RetrievalMode.HYBRID, result.mode)
        assertEquals("elevator", result.items.first().candidate.id)
        assertNotNull(result.items.first().semanticScore)
    }

    @Test fun invalidEmbeddingOutputFallsBackWithoutClaimingSemanticSearch() {
        val provider = TextEmbeddingProvider { listOf(floatArrayOf(Float.NaN)) }
        val result = HybridKnowledgeRanker(provider).rank("ilianalift", "کابین", candidates)
        assertEquals(RetrievalMode.LEXICAL_FALLBACK, result.mode)
    }

    @Test fun blankQueryReturnsNoResults() {
        val result = HybridKnowledgeRanker().rank("ilianalift", "  ", candidates)
        assertTrue(result.items.isEmpty())
    }
}
