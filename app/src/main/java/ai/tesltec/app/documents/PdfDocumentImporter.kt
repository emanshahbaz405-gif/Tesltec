package ai.tesltec.app.documents

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.math.sqrt

/** Imports selectable PDF text and applies local Persian/English OCR to image-only pages. */
class PdfDocumentImporter(private val context: Context) {
    fun import(uri: Uri, onProgress: (Int, Int) -> Unit = { _, _ -> }): ImportedTextDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.take(160)?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.take(160)
            ?: "document.pdf"

        require(DocumentTextFormat.isPdf(displayName, mime)) {
            "فایل انتخاب‌شده PDF معتبر شناخته نشد."
        }

        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_PDF_BYTES) { "حجم PDF از حد مجاز ۲۰ مگابایت بیشتر است." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("خواندن فایل PDF ممکن نشد.")

        val extracted = PdfTextExtractor.extract(context, bytes, onProgress)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return ImportedTextDocument(
            displayName = displayName,
            mimeType = "application/pdf",
            text = extracted,
            byteCount = bytes.size,
            sha256 = hash
        )
    }

    companion object {
        const val MAX_PDF_BYTES = 20 * 1024 * 1024
    }
}

object PdfTextExtractor {
    private const val MAX_PAGES = 300
    private const val MAX_TEXT_CHARS = 2_000_000
    private const val MIN_SELECTABLE_CHARACTERS = 20
    private const val MAX_RENDER_PIXELS = 4_000_000f
    private const val MAX_RENDER_SCALE = 2.0f

    fun extract(
        context: Context,
        pdfBytes: ByteArray,
        onProgress: (completedPages: Int, totalPages: Int) -> Unit = { _, _ -> }
    ): String {
        require(pdfBytes.size in 8..PdfDocumentImporter.MAX_PDF_BYTES) {
            "اندازه فایل PDF نامعتبر است."
        }
        val headerWindow = pdfBytes.copyOfRange(0, minOf(pdfBytes.size, 1024))
        val header = String(headerWindow, Charsets.ISO_8859_1)
        require(header.contains("%PDF-")) { "ساختار فایل PDF معتبر نیست." }

        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(ByteArrayInputStream(pdfBytes)).use { document ->
            val pageCount = document.numberOfPages
            require(pageCount in 1..MAX_PAGES) {
                "PDF باید بین ۱ تا ۳۰۰ صفحه داشته باشد."
            }

            val renderer = PDFRenderer(document)
            val output = StringBuilder()
            var tess: TessBaseAPI? = null
            try {
                for (pageIndex in 0 until pageCount) {
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("پردازش PDF توسط کاربر لغو شد.")
                    }
                    val pageText = PDFTextStripper().apply {
                        startPage = pageIndex + 1
                        endPage = pageIndex + 1
                    }.getText(document).trim()

                    val hasEnoughSelectableText =
                        pageText.count { it.isLetterOrDigit() } >= MIN_SELECTABLE_CHARACTERS
                    val resolvedText = if (hasEnoughSelectableText) {
                        pageText
                    } else {
                        val scale = renderScale(document, pageIndex)
                        val bitmap = renderer.renderImage(pageIndex, scale, ImageType.RGB)
                        try {
                            val api = tess ?: TessBaseAPI().also { created ->
                                val dataPath = TesseractOcrModels.ensureInstalled(context)
                                check(created.init(dataPath.absolutePath, "fas+eng")) {
                                    created.recycle()
                                    "راه‌اندازی موتور OCR فارسی و انگلیسی ناموفق بود."
                                }
                                tess = created
                            }
                            api.setImage(bitmap)
                            val recognized = api.getUTF8Text().orEmpty().trim()
                            listOf(pageText, recognized).filter { it.isNotBlank() }.joinToString("\n")
                        } finally {
                            bitmap.recycle()
                        }
                    }

                    if (resolvedText.isNotBlank()) {
                        if (output.isNotEmpty()) output.append("\n\n")
                        output.append("صفحه ").append(pageIndex + 1).append("\n")
                        output.append(resolvedText)
                        require(output.length <= MAX_TEXT_CHARS) {
                            "متن استخراج‌شده از PDF از سقف ۲ میلیون نویسه بیشتر است."
                        }
                    }
                    onProgress(pageIndex + 1, pageCount)
                }
            } finally {
                tess?.recycle()
            }

            val text = output.toString().trim()
            require(text.isNotBlank()) {
                "از PDF متن قابل‌استخراج یا قابل‌شناسایی پیدا نشد؛ OCR نیز متنی تشخیص نداد."
            }
            return text
        }
    }

    private fun renderScale(document: PDDocument, pageIndex: Int): Float {
        val box = document.getPage(pageIndex).mediaBox
        val pageArea = box.width * box.height
        require(pageArea.isFinite() && pageArea > 0f) { "ابعاد صفحه PDF معتبر نیست." }
        val scale = minOf(MAX_RENDER_SCALE, sqrt(MAX_RENDER_PIXELS / pageArea))
        require(scale >= 0.5f) { "ابعاد صفحه برای OCR ایمن بیش از حد بزرگ است." }
        return scale
    }
}

/** Routes PDF, DOCX and text files through the common encrypted project document store. */
class ProjectDocumentImporter(private val context: Context) {
    fun import(uri: Uri, onPdfProgress: (Int, Int) -> Unit = { _, _ -> }): ImportedTextDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            .orEmpty()
        return when {
            DocumentTextFormat.isDocx(name, mime) -> DocxDocumentImporter(context).import(uri)
            DocumentTextFormat.isXlsx(name, mime) -> XlsxDocumentImporter(context).import(uri)
            DocumentTextFormat.isPdf(name, mime) -> PdfDocumentImporter(context).import(uri, onPdfProgress)
            else -> DocumentTextImporter(resolver).import(uri)
        }
    }
}
