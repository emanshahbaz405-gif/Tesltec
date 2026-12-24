package ai.tesltec.app.documents

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class PdfDocumentImporterInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun createPdf(withText: Boolean): ByteArray {
        PDFBoxResourceLoader.init(context)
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

    private fun createScannedPdf(text: String, rtl: Boolean): ByteArray {
        PDFBoxResourceLoader.init(context)
        val width = 1400
        val height = 500
        val view = TextView(context).apply {
            this.text = text
            textSize = 54f
            setTextColor(Color.BLACK)
            setPadding(36, 36, 36, 36)
            setBackgroundColor(Color.WHITE)
            gravity = if (rtl) Gravity.RIGHT or Gravity.CENTER_VERTICAL else Gravity.LEFT or Gravity.CENTER_VERTICAL
            textDirection = if (rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.WHITE); view.draw(this) }

        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(700f, 250f))
            document.addPage(page)
            val image = LosslessFactory.createFromImage(document, bitmap)
            PDPageContentStream(document, page).use { it.drawImage(image, 0f, 0f, 700f, 250f) }
            document.save(output)
        }
        bitmap.recycle()
        return output.toByteArray()
    }


    private fun createMixedPdf(): ByteArray {
        PDFBoxResourceLoader.init(context)
        val width = 1400
        val height = 500
        val view = TextView(context).apply {
            text = "SECOND PAGE OCR"
            textSize = 54f
            setTextColor(Color.BLACK)
            setPadding(36, 36, 36, 36)
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            textDirection = View.TEXT_DIRECTION_LTR
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(Color.WHITE); view.draw(this) }

        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val textPage = PDPage()
            document.addPage(textPage)
            PDPageContentStream(document, textPage).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 18f)
                stream.newLineAtOffset(40f, 700f)
                stream.showText("FIRST PAGE SELECTABLE TEXT")
                stream.endText()
            }
            val imagePage = PDPage(PDRectangle(700f, 250f))
            document.addPage(imagePage)
            val image = LosslessFactory.createFromImage(document, bitmap)
            PDPageContentStream(document, imagePage).use { it.drawImage(image, 0f, 0f, 700f, 250f) }
            document.save(output)
        }
        bitmap.recycle()
        return output.toByteArray()
    }

    @Test
    fun extractsSelectableTextFromPdfPages() {
        val extracted = PdfTextExtractor.extract(context, createPdf(withText = true))
        assertTrue(extracted.contains("Tesltec PDF text extraction"))
    }

    @Test
    fun recognizesEnglishTextInScannedPdfOffline() {
        val extracted = PdfTextExtractor.extract(context, createScannedPdf("TESLTEC ELEVATOR DESIGN", rtl = false))
        assertTrue(extracted.uppercase().contains("TESLTEC") || extracted.uppercase().contains("ELEVATOR"))
    }

    @Test
    fun recognizesPersianScriptInScannedPdfOffline() {
        val extracted = PdfTextExtractor.extract(context, createScannedPdf("آسانسور ایلیانا لیفت", rtl = true))
        assertTrue(extracted.any { it in '\u0600'..'\u06FF' })
    }

    @Test
    fun reportsBlankOrImageOnlyPdfWithoutRecognizableText() {
        val failure = runCatching {
            PdfTextExtractor.extract(context, createPdf(withText = false))
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("OCR"))
    }

    @Test
    fun preservesSelectableAndOcrTextInMixedPdfPageOrder() {
        val progress = mutableListOf<Pair<Int, Int>>()
        val extracted = PdfTextExtractor.extract(context, createMixedPdf()) { done, total ->
            progress += done to total
        }
        val first = extracted.indexOf("FIRST PAGE SELECTABLE TEXT")
        val second = extracted.uppercase().indexOf("SECOND PAGE OCR")
        assertTrue(first >= 0)
        assertTrue(second > first)
        assertTrue(progress == listOf(1 to 2, 2 to 2))
    }

    @Test
    fun rejectsCorruptPdfBytes() {
        val failure = runCatching {
            PdfTextExtractor.extract(context, "not a pdf".toByteArray())
        }.exceptionOrNull()
        assertTrue(failure != null)
    }
}
