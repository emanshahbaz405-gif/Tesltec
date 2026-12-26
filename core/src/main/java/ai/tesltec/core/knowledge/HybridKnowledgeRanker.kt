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
    ): KnowledgeRetrievalResult {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(limit in 1..50)
        require(minimumSemanticCosine in -1.0..1.0)
        require(minimumLexicalOverride in 0.0..1.0)
        val scoped = candidates.filter { it.projectId == projectId && it.text.isNotBlank() }
        if (query.isBlank() || scoped.isEmpty()) {
            return KnowledgeRetrievalResult(RetrievalMode.LEXICAL_FALLBACK, emptyList())
        }

        val queryTokens = tokenize(query)
        val lexicalRaw = scoped.map { candidate ->
            val titleTokens = tokenize(candidate.title)
            val bodyTokens = tokenize(candidate.text)
            val score = queryTokens.sumOf { token ->
                val titleBoost = if (token in titleTokens) 3.0 else 0.0
                val frequency = bodyTokens.count { it == token }.coerceAtMost(5)
                titleBoost + frequency.toDouble()
            }
            score
        }
        val maxLexical = lexicalRaw.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
        val lexical = lexicalRaw.map { it / maxLexical }

        val vectors = runCatching {
            val provider = embeddingProvider ?: return@runCatching null
            provider.embed(listOf("query: $query") + scoped.map { "passage: " + it.title + "\n" + it.text })
                .takeIf { vectors ->
                    vectors.size == scoped.size + 1 && vectors.isNotEmpty() &&
                        vectors.all { vector -> vector.isNotEmpty() && vector.all { value -> value.isFinite() } } &&
                        vectors.map { vector -> vector.size }.distinct().size == 1
                }
        }.getOrNull()

        val semanticCosines = vectors?.let { values ->
            values.drop(1).map { cosine(values.first(), it).coerceIn(-1.0, 1.0) }
        }
        val ranked = scoped.mapIndexed { index, candidate ->
            val rawCosine = semanticCosines?.get(index)
            val semanticScore = rawCosine?.let { (it + 1.0) / 2.0 }
            val combined = if (semanticScore == null) lexical[index]
                else 0.35 * lexical[index] + 0.65 * semanticScore
            RankedKnowledge(candidate, lexical[index], semanticScore, combined) to rawCosine
        }.filter { (rankedItem, rawCosine) ->
            rankedItem.combinedScore > 0.0 &&
                (rawCosine == null || rawCosine >= minimumSemanticCosine ||
                    rankedItem.lexicalScore >= minimumLexicalOverride)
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
        val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "into", "are", "was",
            "برای", "است", "این", "آن", "از", "به", "در", "با", "که", "را", "های"
        )
    }
}
