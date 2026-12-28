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
                    text.startsWith("query: horsepower") || text.startsWith("query: توان") -> floatArrayOf(1f, 0f)
                    text.startsWith("passage: ") && text.contains("توان موتور") -> floatArrayOf(0.98f, 0.02f)
                    text.startsWith("passage: ") && text.contains("رنگ") -> floatArrayOf(0f, 1f)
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


    @Test fun e5QueryAndPassagePrefixesAreAppliedExactlyOnce() {
        val received = mutableListOf<String>()
        val provider = TextEmbeddingProvider { texts ->
            received += texts
            texts.map { if (it.startsWith("query: ")) floatArrayOf(1f, 0f) else floatArrayOf(0.9f, 0.1f) }
        }
        val result = HybridKnowledgeRanker(provider).rank(
            "ilianalift", "موتور کششی", candidates
        )
        assertEquals(RetrievalMode.HYBRID, result.mode)
        assertEquals("query: موتور کششی", received.first())
        assertTrue(received.drop(1).all { it.startsWith("passage: ") })
        assertEquals(candidates.count { it.projectId == "ilianalift" }, received.size - 1)
    }

    @Test fun otherProjectsNeverReachEmbeddingProvider() {
        val received = mutableListOf<String>()
        val provider = TextEmbeddingProvider { texts ->
            received += texts
            texts.map { floatArrayOf(1f, 0f) }
        }
        HybridKnowledgeRanker(provider).rank("ilianalift", "توان موتور", candidates)
        assertTrue(received.none { it.contains("Invoice workflow") })
        assertTrue(received.drop(1).all { it.startsWith("passage: ") })
    }


    @Test fun weakSemanticSimilarityWithoutLexicalEvidenceReturnsNoContext() {
        val unrelated = listOf(
            KnowledgeCandidate("manual", "ilianalift", "Hydraulic pump", "Oil flow and pressure settings")
        )
        val provider = TextEmbeddingProvider { texts ->
            texts.map { if (it.startsWith("query: ")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f) }
        }
        val result = HybridKnowledgeRanker(provider).rank(
            "ilianalift", "موضوع کاملاً متفاوت", unrelated
        )
        assertEquals(RetrievalMode.HYBRID, result.mode)
        assertTrue("Weak unrelated evidence must not enter the model context.", result.items.isEmpty())
    }

    @Test fun exactLexicalEvidenceCanPassSemanticThreshold() {
        val provider = TextEmbeddingProvider { texts ->
            texts.map { if (it.startsWith("query: ")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f) }
        }
        val result = HybridKnowledgeRanker(provider).rank(
            "ilianalift", "موتور آسانسور", candidates
        )
        assertTrue(result.items.any { it.candidate.id == "elevator" })
    }

    @Test fun memoryPriorityAndExactAssistantOwnershipInfluenceRankingWithoutCrossOwnerLeakage() {
        val notes = listOf(
            KnowledgeCandidate("shared", "ilianalift", "motor", "motor torque design", priority = 5),
            KnowledgeCandidate("urgent", "ilianalift", "motor", "motor torque design", priority = 1, assistantId = "engineering"),
            KnowledgeCandidate("other-owner", "ilianalift", "motor", "motor torque design", priority = 1, assistantId = "sales")
        )
        val result = HybridKnowledgeRanker().rank("ilianalift", "motor torque", notes, assistantId = "engineering")
        assertEquals(listOf("urgent", "shared"), result.items.map { it.candidate.id })
        assertTrue(result.items.none { it.candidate.assistantId == "sales" })
    }

    @Test fun persianAndEnglishQueriesKeepRelevantCandidatesAheadOfTopicNoise() {
        val bilingual = listOf(
            KnowledgeCandidate("shaft", "ilianalift", "محاسبه شفت", "shaft torque and bending calculation"),
            KnowledgeCandidate("decor", "ilianalift", "تزئینات کابین", "cabin color and interior decoration")
        )
        val fa = HybridKnowledgeRanker().rank("ilianalift", "محاسبه گشتاور شفت", bilingual)
        val en = HybridKnowledgeRanker().rank("ilianalift", "shaft torque calculation", bilingual)
        assertEquals("shaft", fa.items.first().candidate.id)
        assertEquals("shaft", en.items.first().candidate.id)
    }

    @Test fun priorityBoostNeverAdmitsLexicallyUnrelatedFallbackCandidates() {
        val unrelated = listOf(
            KnowledgeCandidate("noise", "ilianalift", "رنگ کابین", "تزئینات و نورپردازی", priority = 1)
        )
        val result = HybridKnowledgeRanker().rank("ilianalift", "محاسبه توان موتور", unrelated)
        assertTrue(result.items.isEmpty())
    }

    @Test fun embeddingWorkIsBatchedAndCancellationIsPropagated() {
        val batchSizes = mutableListOf<Int>()
        val candidates = (1..35).map {
            KnowledgeCandidate("doc_$it", "ilianalift", "motor", "traction motor torque")
        }
        val provider = TextEmbeddingProvider { texts ->
            batchSizes += texts.size
            texts.map { floatArrayOf(1f, 0f) }
        }
        val ranked = HybridKnowledgeRanker(provider).rank("ilianalift", "motor torque", candidates)
        assertEquals(RetrievalMode.HYBRID, ranked.mode)
        assertTrue(batchSizes.all { it <= 16 })
        assertEquals(36, batchSizes.sum())

        val cancelled = org.junit.Assert.assertThrows(
            kotlinx.coroutines.CancellationException::class.java
        ) {
            HybridKnowledgeRanker(provider).rank(
                "ilianalift", "motor", candidates, checkCancelled = {
                    throw kotlinx.coroutines.CancellationException("test cancellation")
                }
            )
        }
        assertEquals("test cancellation", cancelled.message)
    }

    @Test fun blankQueryReturnsNoResults() {
        val result = HybridKnowledgeRanker().rank("ilianalift", "  ", candidates)
        assertTrue(result.items.isEmpty())
    }
}
