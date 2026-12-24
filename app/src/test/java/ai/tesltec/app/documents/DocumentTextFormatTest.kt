package ai.tesltec.app.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTextFormatTest {
    @Test fun recognizesTxtAndMarkdownExtensionsEvenWhenProviderMimeIsGeneric() {
        assertTrue(DocumentTextFormat.isSupported("notes.txt", "application/octet-stream"))
        assertTrue(DocumentTextFormat.isSupported("guide.MD", "application/octet-stream"))
    }

    @Test fun recognizesMarkdownMimeTypes() {
        assertTrue(DocumentTextFormat.isSupported("README", "text/markdown"))
        assertTrue(DocumentTextFormat.isSupported("README", "text/x-markdown"))
    }

    @Test fun recognizesPdfAndContinuesToRejectFormatsWithoutAParser() {
        assertTrue(DocumentTextFormat.isSupported("manual.PDF", "application/pdf"))
        assertTrue(DocumentTextFormat.isSupported("manual.pdf", "application/octet-stream"))
        assertFalse(DocumentTextFormat.isSupported("sheet.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
    }

    @Test fun normalizesMimeFromKnownExtension() {
        assertEquals("text/markdown", DocumentTextFormat.normalizeMime("README.md", "application/octet-stream"))
        assertEquals("text/plain", DocumentTextFormat.normalizeMime("notes.txt", ""))
    }
}
