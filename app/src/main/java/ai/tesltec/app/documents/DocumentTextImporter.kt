package ai.tesltec.app.documents

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream

data class ImportedTextDocument(
    val displayName: String,
    val mimeType: String,
    val text: String,
    val byteCount: Int
)

/** Imports bounded plain-text/Markdown documents selected through Android's Storage Access Framework. */
class DocumentTextImporter(private val resolver: ContentResolver) {
    fun import(uri: Uri): ImportedTextDocument {
        val mime = resolver.getType(uri).orEmpty().lowercase()
        require(mime in ALLOWED_MIME_TYPES) { "فعلاً فقط فایل متنی و Markdown پشتیبانی می‌شود." }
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
        val text = String(bytes, Charsets.UTF_8)
        require(!text.contains('\u0000')) { "فایل انتخاب‌شده متن معتبر نیست." }
        return ImportedTextDocument(
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.take(160) ?: "document",
            mimeType = mime,
            text = text,
            byteCount = bytes.size
        )
    }

    companion object {
        private const val MAX_BYTES = 2 * 1024 * 1024
        private val ALLOWED_MIME_TYPES = setOf("text/plain", "text/markdown", "text/x-markdown")
    }
}
