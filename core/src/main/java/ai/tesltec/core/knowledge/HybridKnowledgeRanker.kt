package ai.tesltec.core.knowledge

/** Text encoder contract. Implementations must return a finite, non-empty vector per input. */
fun interface TextEmbeddingProvider {
    fun embed(texts: List<String>): List<FloatArray>
}

data class KnowledgeCandidate(
    val id: String,
    val projectId: String,
    val title: String,
    val text: String,
    /** Memory priority uses 1 as highest and 5 as lowest; documents keep neutral priority 3. */
    val priority: Int = 3,
    /** Null denotes a project-shared record; non-null denotes a specialist-owned record. */
    val assistantId: String? = null,
)

enum class RetrievalMode { HYBRID, LEXICAL_FALLBACK }

data class RankedKnowledge(
    val candidate: KnowledgeCandidate,
    val lexicalScore: Double,
    val semanticScore: Double?,
    val combinedScore: Double,
)

data class KnowledgeRetrievalResult(
    val mode: RetrievalMode,
    val items: List<RankedKnowledge>,
)

/**
 * Project-scoped hybrid retrieval. Vector similarity is only enabled when a real embedding
 * provider is supplied and returns compatible vectors; otherwise this explicitly falls back
 * to lexical ranking rather than pretending keyword overlap is semantic understanding.
 */
class HybridKnowledgeRanker(
    private val embeddingProvider: TextEmbeddingProvider? = null,
    private val minimumSemanticCosine: Double = 0.35,
    private val minimumLexicalOverride: Double = 0.50,
) {
    fun rank(
        projectId: String,
        query: String,
        candidates: List<KnowledgeCandidate>,
        limit: Int = 5,
        assistantId: String? = null,
        checkCancelled: () -> Unit = {},
    ): KnowledgeRetrievalResult {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(limit in 1..50)
        require(minimumSemanticCosine in -1.0..1.0)
        require(minimumLexicalOverride in 0.0..1.0)
        assistantId?.let { require(it.matches(Regex("[A-Za-z0-9_.-]{1,80}"))) }
        val scoped = candidates.filter {
            it.projectId == projectId && it.text.isNotBlank() &&
                it.priority in 1..5 && (it.assistantId == null || it.assistantId == assistantId)
        }
        if (query.isBlank() || scoped.isEmpty()) {
            return KnowledgeRetrievalResult(RetrievalMode.LEXICAL_FALLBACK, emptyList())
        }

        val queryTokens = tokenize(query)
        val lexicalRaw = scoped.map { candidate ->
            val titleTokens = tokenize(candidate.title)
            val bodyTokens = tokenize(candidate.text)
            queryTokens.sumOf { token ->
                val titleBoost = if (token in titleTokens) 3.0 else 0.0
                val frequency = bodyTokens.count { it == token }.coerceAtMost(5)
                titleBoost + frequency.toDouble()
            }
        }
        val maxLexical = lexicalRaw.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
        val lexical = lexicalRaw.map { it / maxLexical }

        val vectors = try {
            val provider = embeddingProvider
            if (provider == null) null else {
                val inputs = listOf("query: $query") +
                    scoped.map { "passage: " + it.title + "\n" + it.text }
                val encoded = mutableListOf<FloatArray>()
                inputs.chunked(EMBEDDING_BATCH_SIZE).forEach { batch ->
                    checkCancelled()
                    encoded += provider.embed(batch)
                }
                checkCancelled()
                encoded.takeIf { values ->
                    values.size == scoped.size + 1 && values.isNotEmpty() &&
                        values.all { vector -> vector.isNotEmpty() && vector.all { value -> value.isFinite() } } &&
                        values.map { vector -> vector.size }.distinct().size == 1
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val semanticCosines = vectors?.let { values ->
            values.drop(1).map { cosine(values.first(), it).coerceIn(-1.0, 1.0) }
        }
        val ranked = scoped.mapIndexed { index, candidate ->
            val rawCosine = semanticCosines?.get(index)
            val semanticScore = rawCosine?.let { (it + 1.0) / 2.0 }
            val base = if (semanticScore == null) lexical[index]
                else 0.35 * lexical[index] + 0.65 * semanticScore
            // Small, bounded metadata boosts never override strong relevance evidence.
            val priorityBoost = (5 - candidate.priority) * 0.012
            val ownershipBoost = if (assistantId != null && candidate.assistantId == assistantId) 0.025 else 0.0
            val combined = (base + priorityBoost + ownershipBoost).coerceAtMost(1.0)
            Triple(RankedKnowledge(candidate, lexical[index], semanticScore, combined), rawCosine, base)
        }.filter { (item, rawCosine, baseEvidence) ->
            baseEvidence > 0.0 &&
                (rawCosine == null || rawCosine >= minimumSemanticCosine ||
                    item.lexicalScore >= minimumLexicalOverride)
        }.map { it.first }
            .sortedWith(compareByDescending<RankedKnowledge> { it.combinedScore }
                .thenByDescending { it.candidate.id })
            .take(limit)
        return KnowledgeRetrievalResult(
            if (semanticCosines == null) RetrievalMode.LEXICAL_FALLBACK else RetrievalMode.HYBRID,
            ranked
        )
    }

    private fun cosine(left: FloatArray, right: FloatArray): Double {
        if (left.size != right.size) return 0.0
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        for (i in left.indices) {
            dot += left[i] * right[i]
            leftNorm += left[i] * left[i]
            rightNorm += right[i] * right[i]
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) return 0.0
        return dot / (kotlin.math.sqrt(leftNorm) * kotlin.math.sqrt(rightNorm))
    }

    private fun tokenize(value: String): List<String> =
        Regex("[\\p{L}\\p{N}]{2,}")
            .findAll(value.lowercase())
            .map { it.value }
            .filterNot { it in STOP_WORDS }
            .toList()

    private companion object {
        const val EMBEDDING_BATCH_SIZE = 16
        val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "into", "are", "was",
            "برای", "است", "این", "آن", "از", "به", "در", "با", "که", "را", "های"
        )
    }
}
