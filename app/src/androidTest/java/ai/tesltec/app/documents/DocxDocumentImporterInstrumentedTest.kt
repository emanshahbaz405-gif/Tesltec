package ai.tesltec.app.documents

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocxDocumentImporterInstrumentedTest {
    private fun createDocx(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            fun add(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            add("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="xml" ContentType="application/xml"/>
                </Types>""".trimIndent())
            add("word/document.xml", """<?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>DOCX paragraph one</w:t></w:r></w:p>
                    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>DOCX table cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                    <w:p><w:r><w:t>DOCX paragraph two</w:t></w:r></w:p>
                  </w:body>
                </w:document>""".trimIndent())
        }
        return output.toByteArray()
    }

    @Test fun extractsParagraphsAndTableCellTextInDocumentOrder() {
        val text = DocxTextExtractor.extract(createDocx())
        assertTrue(text.contains("DOCX paragraph one"))
        assertTrue(text.contains("DOCX table cell"))
        assertTrue(text.contains("DOCX paragraph two"))
        assertTrue(text.indexOf("DOCX paragraph one") < text.indexOf("DOCX table cell"))
        assertTrue(text.indexOf("DOCX table cell") < text.indexOf("DOCX paragraph two"))
    }

    @Test fun rejectsZipFilesThatAreNotDocxPackages() {
        val failure = runCatching { DocxTextExtractor.extract(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 1, 2)) }.exceptionOrNull()
        assertTrue(failure != null)
    }
}
