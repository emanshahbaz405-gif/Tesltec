package ai.tesltec.core.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentChunkerTest {
    @Test fun splitsLongPersianAndEnglishTextWithBoundedOverlapAndStableOffsets() {
        val paragraph = "محاسبه توان موتور آسانسور و گشتاور فلکه کششی؛ traction motor torque and sheave calculation. "
        val source = paragraph.repeat(90)
        val chunks = DocumentChunker(maxChars = 600, overlapChars = 90).split(source)

        assertTrue(chunks.size > 2)
        assertTrue(chunks.all { it.text.length <= 600 })
        assertEquals(chunks.indices.toList(), chunks.map { it.index })
        assertEquals(source.substring(chunks.first().startOffset, chunks.first().endOffset).trim(), chunks.first().text)
        for (pair in chunks.zipWithNext()) {
            assertTrue(pair.first.endOffset > pair.second.startOffset)
            assertEquals(
                source.substring(pair.second.startOffset, pair.second.endOffset).trim(),
                pair.second.text
            )
        }
        assertTrue(chunks.last().endOffset == source.length)
    }

    @Test fun chunkGenerationStopsAtConfiguredBound() {
        val chunks = DocumentChunker(maxChars = 300, overlapChars = 30)
            .split("important section ".repeat(20_000), maxChunks = 7)
        assertEquals(7, chunks.size)
        assertEquals("important section ".repeat(20_000).length, chunks.last().endOffset)
        assertTrue(chunks.last().startOffset > chunks[5].startOffset)
    }

    @Test fun preservesShortDocumentsAndReturnsEmptyForBlankInput() {
        val text = "متن کوتاه سند"
        val chunks = DocumentChunker().split(text)
        assertEquals(1, chunks.size)
        assertEquals(text, chunks.single().text)
        assertTrue(DocumentChunker().split("  \n ").isEmpty())
    }

    @Test fun everyChunkHasAStableSourceRangeAndAdjacentChunksOverlap() {
        val source = (1..200).joinToString(" ") { "segment$it" }
        val chunks = DocumentChunker(maxChars = 300, overlapChars = 60).split(source)
        assertTrue(chunks.size > 1)
        chunks.forEach { chunk ->
            assertTrue(chunk.startOffset >= 0)
            assertTrue(chunk.endOffset <= source.length)
            assertTrue(chunk.startOffset < chunk.endOffset)
        }
        assertTrue(chunks.zipWithNext().all { (left, right) ->
            right.startOffset < left.endOffset
        })
    }
}
