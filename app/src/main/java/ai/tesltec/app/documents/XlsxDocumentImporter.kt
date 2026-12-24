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

class XlsxDocumentImporter(private val context: Context) {
    fun import(uri: Uri): ImportedTextDocument {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.take(160)?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.take(160) ?: "workbook.xlsx"
        require(DocumentTextFormat.isXlsx(name, mime)) { "فایل انتخاب‌شده XLSX معتبر شناخته نشد." }
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            var total = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= MAX_BYTES) { "حجم XLSX از حد مجاز ۲۰ مگابایت بیشتر است." }
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        } ?: error("خواندن فایل XLSX ممکن نشد.")
        val text = XlsxTextExtractor.extract(bytes)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return ImportedTextDocument(name, XLSX_MIME, text, bytes.size, hash)
    }
    companion object {
        const val MAX_BYTES = 20 * 1024 * 1024
        const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    }
}

object XlsxTextExtractor {
    private const val MAX_EXPANDED = 80 * 1024 * 1024
    private const val MAX_PART = 30 * 1024 * 1024
    private const val MAX_TEXT = 2_000_000
    private const val MAX_CELLS = 250_000
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private data class Sheet(val name: String, val rid: String)
    private data class Rel(val target: String, val external: Boolean)

    fun extract(bytes: ByteArray): String {
        require(bytes.size in 4..XlsxDocumentImporter.MAX_BYTES &&
            bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            "ساختار یا اندازه فایل XLSX معتبر نیست."
        }
        val parts = linkedMapOf<String, ByteArray>()
        var expanded = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val keep = name == "[Content_Types].xml" || name == "xl/workbook.xml" ||
                    name == "xl/_rels/workbook.xml.rels" || name == "xl/sharedStrings.xml" ||
                    (name.startsWith("xl/worksheets/") && name.endsWith(".xml"))
                if (keep) require(!parts.containsKey(name)) { "بخش تکراری در XLSX پیدا شد." }
                val out = if (keep) ByteArrayOutputStream() else null
                val buffer = ByteArray(8192)
                var partSize = 0
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    expanded += n
                    partSize += n
                    require(expanded <= MAX_EXPANDED) { "محتوای بازشده XLSX از سقف ایمنی بیشتر است." }
                    if (keep) {
                        require(partSize <= MAX_PART) { "بخش XML فایل XLSX بیش از حد بزرگ است." }
                        out!!.write(buffer, 0, n)
                    }
                }
                if (keep) parts[name] = out!!.toByteArray()
                zip.closeEntry()
            }
        }
        require(parts.containsKey("[Content_Types].xml") && parts.containsKey("xl/workbook.xml") &&
            parts.containsKey("xl/_rels/workbook.xml.rels")) { "ساختار استاندارد XLSX پیدا نشد." }
        val sheets = parseWorkbook(parts.getValue("xl/workbook.xml"))
        val rels = parseRels(parts.getValue("xl/_rels/workbook.xml.rels"))
        val shared = parts["xl/sharedStrings.xml"]?.let(::parseShared).orEmpty()
        val result = StringBuilder()
        var cellCount = 0
        sheets.forEach { sheet ->
            val rel = rels[sheet.rid] ?: error("ارتباط برگه " + sheet.name + " پیدا نشد.")
            require(!rel.external) { "ارتباط خارجی در XLSX مجاز نیست." }
            val path = resolvePath(rel.target)
            val xml = parts[path] ?: error("محتوای برگه " + sheet.name + " موجود نیست.")
            val cells = parseSheet(xml, shared) {
                cellCount++
                require(cellCount <= MAX_CELLS) { "تعداد خانه‌های XLSX از سقف ۲۵۰ هزار بیشتر است." }
            }
            if (cells.isNotEmpty()) {
                append(result, "برگه: " + sheet.name + "\n")
                cells.forEach { (ref, value) -> append(result, if (ref.isBlank()) value + "\n" else ref + ": " + value + "\n") }
                append(result, "\n")
            }
        }
        return result.toString().trim().also {
            require(it.isNotBlank()) { "از فایل XLSX مقدار متنی قابل‌استخراج پیدا نشد." }
        }
    }

    private fun parser(bytes: ByteArray) = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setInput(ByteArrayInputStream(bytes), "UTF-8")
    }
    private fun local(s: String) = s.substringAfter(':')
    private fun attr(p: XmlPullParser, name: String): String? {
        p.getAttributeValue(null, name)?.let { return it }
        for (i in 0 until p.attributeCount) if (local(p.getAttributeName(i)) == name) return p.getAttributeValue(i)
        return null
    }
    private fun parseWorkbook(xml: ByteArray): List<Sheet> {
        val p = parser(xml)
        val out = mutableListOf<Sheet>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && local(p.name) == "sheet") {
                val rid = p.getAttributeValue(REL_NS, "id") ?: attr(p, "id")
                    ?: error("شناسه ارتباط برگه در workbook.xml موجود نیست.")
                out += Sheet(attr(p, "name") ?: ("Sheet " + (out.size + 1)), rid)
                require(out.size <= 256) { "تعداد برگه‌های XLSX از سقف ۲۵۶ بیشتر است." }
            }
        }
        require(out.isNotEmpty()) { "فایل XLSX هیچ برگه‌ای ندارد." }
        return out
    }
    private fun parseRels(xml: ByteArray): Map<String, Rel> {
        val p = parser(xml)
        val out = linkedMapOf<String, Rel>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && local(p.name) == "Relationship") {
                val id = attr(p, "Id") ?: continue
                val target = attr(p, "Target") ?: continue
                out[id] = Rel(target, attr(p, "TargetMode").equals("External", true))
            }
        }
        return out
    }
    private fun parseShared(xml: ByteArray): List<String> {
        val p = parser(xml)
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var item = false
        var text = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (local(p.name)) {
                    "si" -> { item = true; current.setLength(0) }
                    "t" -> if (item) text = true
                }
                XmlPullParser.TEXT -> if (item && text) current.append(p.text)
                XmlPullParser.END_TAG -> when (local(p.name)) {
                    "t" -> text = false
                    "si" -> if (item) { out += current.toString(); item = false
                        require(out.size <= MAX_CELLS) { "تعداد رشته‌های مشترک بیش از حد مجاز است." } }
                }
            }
        }
        return out
    }
    private fun parseSheet(xml: ByteArray, shared: List<String>, onCell: () -> Unit): List<Pair<String, String>> {
        val p = parser(xml)
        val out = mutableListOf<Pair<String, String>>()
        var cell = false
        var type = ""
        var ref = ""
        var inValue = false
        var inInline = false
        val value = StringBuilder()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (local(p.name)) {
                    "c" -> { cell = true; type = attr(p, "t").orEmpty(); ref = attr(p, "r").orEmpty(); value.setLength(0) }
                    "v" -> if (cell) inValue = true
                    "t" -> if (cell && type == "inlineStr") inInline = true
                }
                XmlPullParser.TEXT -> if (cell && (inValue || inInline)) value.append(p.text)
                XmlPullParser.END_TAG -> when (local(p.name)) {
                    "v" -> inValue = false
                    "t" -> inInline = false
                    "c" -> if (cell) {
                        var v = value.toString()
                        if (type == "s" && v.isNotBlank()) {
                            val index = v.toIntOrNull() ?: error("شاخص shared string نامعتبر است.")
                            v = shared.getOrNull(index) ?: error("ارجاع shared string خارج از محدوده است.")
                        } else if (type == "b") v = if (v == "1") "TRUE" else if (v == "0") "FALSE" else v
                        if (v.isNotBlank()) { onCell(); out += ref to v }
                        cell = false; inValue = false; inInline = false
                    }
                }
            }
        }
        return out
    }
    private fun resolvePath(target: String): String {
        val normalized = target.replace('\\', '/')
        val source = if (normalized.startsWith("/")) normalized.removePrefix("/") else "xl/" + normalized
        val segments = mutableListOf<String>()
        source.split('/').forEach {
            when (it) {
                "", "." -> Unit
                ".." -> { require(segments.isNotEmpty()); segments.removeAt(segments.lastIndex) }
                else -> segments += it
            }
        }
        return segments.joinToString("/").also {
            require(it.startsWith("xl/worksheets/") && it.endsWith(".xml")) { "مسیر برگه XLSX نامعتبر است." }
        }
    }
    private fun append(out: StringBuilder, value: String) {
        require(out.length + value.length <= MAX_TEXT) { "متن استخراج‌شده از XLSX از سقف ۲ میلیون نویسه بیشتر است." }
        out.append(value)
    }
}
