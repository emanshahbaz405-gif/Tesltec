package ai.tesltec.app.documents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XlsxDocumentImporterInstrumentedTest {
    private fun createWorkbook(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            fun add(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            add("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/></Types>""")
            add("xl/workbook.xml", """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="First" sheetId="1" r:id="rId1"/><sheet name="Second" sheetId="2" r:id="rId2"/></sheets></workbook>""")
            add("xl/_rels/workbook.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="worksheet" Target="worksheets/sheet2.xml"/></Relationships>""")
            add("xl/sharedStrings.xml", """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Shared product</t></si><si><r><t>Rich </t></r><r><t>string</t></r></si></sst>""")
            add("xl/worksheets/sheet1.xml", """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>Inline item</t></is></c></row><row r="2"><c r="A2"><f>2+3</f><v>5</v></c><c r="B2" t="s"><v>1</v></c></row></sheetData></worksheet>""")
            add("xl/worksheets/sheet2.xml", """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Second sheet value</t></is></c></row></sheetData></worksheet>""")
        }
        return output.toByteArray()
    }

    @Test fun extractsSharedInlineAndCachedFormulaValuesInWorkbookSheetOrder() {
        val text = XlsxTextExtractor.extract(createWorkbook())
        assertTrue(text.contains("Shared product"))
        assertTrue(text.contains("Inline item"))
        assertTrue(text.contains("A2: 5"))
        assertTrue(text.contains("Rich string"))
        assertTrue(text.contains("Second sheet value"))
        assertTrue(text.indexOf("برگه: First") < text.indexOf("برگه: Second"))
        assertTrue(text.indexOf("Shared product") < text.indexOf("Second sheet value"))
        assertFalse(text.contains("2+3"))
    }

    @Test fun rejectsZipFilesThatAreNotXlsxPackages() {
        val failure = runCatching { XlsxTextExtractor.extract(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 1, 2)) }.exceptionOrNull()
        assertTrue(failure != null)
    }
}
