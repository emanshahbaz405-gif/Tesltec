package ai.tesltec.app.documents

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** Imports selectable text from ordinary PDFs. Scanned-page OCR is deliberately not implied. */
class PdfDocumentImporter(private val context: Context) {
    fun import(uri: Uri): ImportedTextDocument {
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

        val extracted = PdfTextExtractor.extract(context, bytes)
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

    fun extract(context: Context, pdfBytes: ByteArray): String {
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
            val text = PDFTextStripper().getText(document).trim()
            require(text.isNotBlank()) {
                "از این PDF متن قابل‌استخراج پیدا نشد؛ احتمالاً فایل اسکن‌شده است و به OCR نیاز دارد."
            }
            require(text.length <= MAX_TEXT_CHARS) {
                "متن استخراج‌شده از PDF از سقف ۲ میلیون نویسه بیشتر است."
            }
            return text
        }
    }
}

/** Routes PDF, DOCX and text files through the common encrypted project document store. */
class ProjectDocumentImporter(private val context: Context) {
    fun import(uri: Uri): ImportedTextDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            .orEmpty()
        return when {
            DocumentTextFormat.isDocx(name, mime) -> DocxDocumentImporter(context).import(uri)
            DocumentTextFormat.isXlsx(name, mime) -> XlsxDocumentImporter(context).import(uri)
            DocumentTextFormat.isPdf(name, mime) -> PdfDocumentImporter(context).import(uri)
            else -> DocumentTextImporter(resolver).import(uri)
        }
    }
}
