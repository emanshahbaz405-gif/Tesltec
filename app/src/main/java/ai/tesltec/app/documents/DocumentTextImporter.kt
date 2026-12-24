package ai.tesltec.app.documents

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

data class ImportedTextDocument(
    val displayName: String,
    val mimeType: String,
    val text: String,
    val byteCount: Int,
    val sha256: String
)

object DocumentTextFormat {
    fun isTextSupported(displayName: String, mimeType: String): Boolean {
        val extension = displayName.substringAfterLast('.', "").lowercase()
        return extension in setOf("txt", "md") ||
            mimeType.lowercase() in setOf("text/plain", "text/markdown", "text/x-markdown")
    }

    fun isPdf(displayName: String, mimeType: String): Boolean =
        displayName.substringAfterLast('.', "").equals("pdf", ignoreCase = true) ||
            mimeType.lowercase() in setOf("application/pdf", "application/x-pdf")

    fun isDocx(displayName: String, mimeType: String): Boolean =
        displayName.substringAfterLast('.', "").equals("docx", ignoreCase = true) ||
            mimeType.lowercase() == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    fun isXlsx(displayName: String, mimeType: String): Boolean =
        displayName.substringAfterLast('.', "").equals("xlsx", ignoreCase = true) ||
            mimeType.lowercase() == XlsxDocumentImporter.XLSX_MIME

    fun isSupported(displayName: String, mimeType: String): Boolean =
        isTextSupported(displayName, mimeType) || isPdf(displayName, mimeType) || isDocx(displayName, mimeType) || isXlsx(displayName, mimeType)

    fun normalizeMime(displayName: String, mimeType: String): String =
        when (displayName.substringAfterLast('.', "").lowercase()) {
            "md" -> "text/markdown"
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> XlsxDocumentImporter.XLSX_MIME
            else -> mimeType.lowercase().ifBlank { "application/octet-stream" }
        }
}

class DocumentTextImporter(private val resolver: ContentResolver) {
    fun import(uri: Uri): ImportedTextDocument {
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val metadata = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        val displayName = metadata?.take(160)?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.take(160) ?: "document"
        require(DocumentTextFormat.isTextSupported(displayName, mime)) {
            "در این مرحله فقط فایل‌های TXT و Markdown پشتیبانی می‌شوند."
        }
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_BYTES) { "حجم سند از حد مجاز ۲ مگابایت بیشتر است." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("خواندن فایل انتخاب‌شده ممکن نشد.")
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        require(!text.contains('\u0000')) { "فایل انتخاب‌شده متن معتبر نیست." }
        return ImportedTextDocument(
            displayName, DocumentTextFormat.normalizeMime(displayName, mime), text, bytes.size,
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        )
    }

    companion object { private const val MAX_BYTES = 2 * 1024 * 1024 }
}
