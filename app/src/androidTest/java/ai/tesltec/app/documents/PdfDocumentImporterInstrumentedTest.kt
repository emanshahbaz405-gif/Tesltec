package ai.tesltec.app.documents

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class PdfDocumentImporterInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun createPdf(withText: Boolean): ByteArray {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            if (withText) {
                PDPageContentStream(document, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(40f, 700f)
                    stream.showText("Tesltec PDF text extraction")
                    stream.endText()
                }
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    @Test fun extractsSelectableTextFromPdfPages() {
        val extracted = PdfTextExtractor.extract(context, createPdf(withText = true))
        assertTrue(extracted.contains("Tesltec PDF text extraction"))
    }

    @Test fun reportsScannedOrImageOnlyPdfAsNeedingOcr() {
        val failure = runCatching {
            PdfTextExtractor.extract(context, createPdf(withText = false))
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("OCR"))
    }
}
