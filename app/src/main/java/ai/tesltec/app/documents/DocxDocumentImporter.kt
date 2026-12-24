package ai.tesltec.app.documents

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Extracts paragraph, table-cell, tab and line-break text from a DOCX main document part. */
class DocxDocumentImporter(private val context: Context) {
    fun import(uri: Uri): ImportedTextDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.take(160)?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.take(160)
            ?: "document.docx"

        require(DocumentTextFormat.isDocx(displayName, mime)) {
            "فایل انتخاب‌شده DOCX معتبر شناخته نشد."
        }

        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_DOCX_BYTES) { "حجم DOCX از حد مجاز ۲۰ مگابایت بیشتر است." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("خواندن فایل DOCX ممکن نشد.")

        val extracted = DocxTextExtractor.extract(bytes)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return ImportedTextDocument(
            displayName = displayName,
            mimeType = DOCX_MIME,
            text = extracted,
            byteCount = bytes.size,
            sha256 = hash
        )
    }

    companion object {
        const val MAX_DOCX_BYTES = 20 * 1024 * 1024
        const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    }
}

object DocxTextExtractor {
    private const val MAX_XML_BYTES = 20 * 1024 * 1024
    private const val MAX_UNCOMPRESSED_BYTES = 40 * 1024 * 1024
    private const val MAX_TEXT_CHARS = 2_000_000

    fun extract(docxBytes: ByteArray): String {
        require(docxBytes.size in 4..DocxDocumentImporter.MAX_DOCX_BYTES) {
            "اندازه فایل DOCX نامعتبر است."
        }
        require(docxBytes[0] == 'P'.code.toByte() && docxBytes[1] == 'K'.code.toByte()) {
            "ساختار فایل DOCX معتبر نیست."
        }

        var documentXml: ByteArray? = null
        var hasContentTypes = false
        var expandedTotal = 0
        ZipInputStream(ByteArrayInputStream(docxBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val isContentTypes = entry.name == "[Content_Types].xml"
                val isDocument = entry.name == "word/document.xml"
                if (isContentTypes) hasContentTypes = true
                if (isDocument) require(documentXml == null) { "بخش اصلی DOCX تکراری است." }
                val output = if (isDocument) ByteArrayOutputStream() else null
                val buffer = ByteArray(8192)
                var entryBytes = 0
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    entryBytes += count
                    expandedTotal += count
                    require(expandedTotal <= MAX_UNCOMPRESSED_BYTES) {
                        "محتوای بازشده DOCX از سقف ایمنی بیشتر است."
                    }
                    if (isDocument) {
                        require(entryBytes <= MAX_XML_BYTES) {
                            "بخش اصلی DOCX از حد مجاز ۲۰ مگابایت بیشتر است."
                        }
                        output!!.write(buffer, 0, count)
                    }
                }
                if (isDocument) documentXml = output!!.toByteArray()
                zip.closeEntry()
            }
        }
        require(hasContentTypes && documentXml != null) {
            "فایل ZIP انتخاب‌شده ساختار استاندارد DOCX ندارد."
        }
        return parseDocumentXml(documentXml!!)
    }

    private fun parseDocumentXml(xmlBytes: ByteArray): String {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val result = StringBuilder()
        val paragraph = StringBuilder()
        var inParagraph = false
        var textDepth = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name.substringAfter(':')) {
                    "p" -> {
                        inParagraph = true
                        paragraph.setLength(0)
                    }
                    "t" -> if (inParagraph) textDepth++
                    "tab" -> if (inParagraph) paragraph.append('\t')
                    "br", "cr" -> if (inParagraph) paragraph.append('\n')
                }
                XmlPullParser.TEXT -> if (inParagraph && textDepth > 0) {
                    paragraph.append(parser.text)
                    require(result.length + paragraph.length <= MAX_TEXT_CHARS) {
                        "متن استخراج‌شده از DOCX از سقف ۲ میلیون نویسه بیشتر است."
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name.substringAfter(':')) {
                    "t" -> if (textDepth > 0) textDepth--
                    "p" -> if (inParagraph) {
                        if (paragraph.isNotEmpty()) {
                            result.append(paragraph).append('\n')
                            require(result.length <= MAX_TEXT_CHARS) {
                                "متن استخراج‌شده از DOCX از سقف ۲ میلیون نویسه بیشتر است."
                            }
                        }
                        inParagraph = false
                        textDepth = 0
                    }
                }
            }
            event = parser.next()
        }
        val text = result.toString().trim()
        require(text.isNotBlank()) {
            "از فایل DOCX متن قابل‌استخراج پیدا نشد یا سند خالی است."
        }
        return text
    }
}

/** Adds DOCX to the shared project-scoped document import pipeline. */
