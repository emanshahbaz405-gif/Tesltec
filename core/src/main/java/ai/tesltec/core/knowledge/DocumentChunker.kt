package ai.tesltec.core.knowledge

data class DocumentChunk(
    val index: Int,
    /** Kotlin string offsets into the original extracted text; endExclusive is exclusive. */
    val startOffset: Int,
    val endOffset: Int,
    val text: String,
)

/** Deterministic bounded chunking with overlap and source offsets for traceable citations. */
class DocumentChunker(
    private val maxChars: Int = 1_200,
    private val overlapChars: Int = 180,
) {
    init {
        require(maxChars in 256..8_000)
        require(overlapChars in 0 until maxChars)
    }

    fun split(\n        text: String,\n        maxChunks: Int = 1_000,\n        checkCancelled: () -> Unit = {},\n    ): List<DocumentChunk> {\n        require(maxChunks in 1..10_000)
        if (text.isBlank()) return emptyList()
        val chunks = mutableListOf<DocumentChunk>()
        var start = 0
        while (start < text.length && chunks.size < maxChunks) {\n            if (chunks.size % 16 == 0) checkCancelled()
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val floor = start + (maxChars * 2 / 3)
                val boundary = sequenceOf(
                    text.lastIndexOf("\\n\\n", end - 1).takeIf { it >= floor }?.plus(2),
                    text.lastIndexOf('\\n', end - 1).takeIf { it >= floor }?.plus(1),
                    text.lastIndexOf(' ', end - 1).takeIf { it >= floor }?.plus(1),
                    text.lastIndexOf('،', end - 1).takeIf { it >= floor }?.plus(1),
                    text.lastIndexOf('.', end - 1).takeIf { it >= floor }?.plus(1),
                ).filterNotNull().maxOrNull()
                if (boundary != null && boundary > start) end = boundary
            }
            if (end <= start) end = minOf(start + maxChars, text.length)
            val chunkText = text.substring(start, end).trim()
            if (chunkText.isNotEmpty()) {
                chunks += DocumentChunk(chunks.size, start, end, chunkText)
            }
            if (end >= text.length) break
            val next = (end - overlapChars).coerceAtLeast(start + 1)
            start = next
        }
        return chunks
    }
}
