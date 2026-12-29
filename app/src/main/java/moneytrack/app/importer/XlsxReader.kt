package moneytrack.app.importer

import android.util.Xml
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

/**
 * Reads the cell text of every sheet in an .xlsx file, entirely in memory. An .xlsx file is a zip
 * of XML parts, so Android's own XML parser is enough and no spreadsheet library is needed.
 */
object XlsxReader {
    fun isXlsx(bytes: ByteArray): Boolean =
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && entries(bytes).keys.any { it.startsWith("xl/worksheets/") }

    /** Each sheet in workbook order, as rows of cell text by column index. */
    fun sheets(bytes: ByteArray): List<List<List<String>>> {
        val parts = entries(bytes)
        val shared = parts["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        return parts.keys.filter { it.matches(Regex("xl/worksheets/sheet[0-9]+\\.xml")) }
            .sortedBy { it.filter(Char::isDigit).toInt() }
            .map { sheet(parts.getValue(it), shared) }
    }

    private fun entries(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e -> if (!e.isDirectory && size < 200) put(e.name, zip.readBytes()) }
            }
        }
    }

    private fun parser(xml: ByteArray): XmlPullParser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(xml), "UTF-8") }

    private fun sharedStrings(xml: ByteArray): List<String> {
        val p = parser(xml)
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var inItem = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> if (p.name == "si") { inItem = true; current.clear() }
                XmlPullParser.TEXT -> if (inItem) current.append(p.text)
                XmlPullParser.END_TAG -> if (p.name == "si") { inItem = false; out += current.toString() }
            }
        }
        return out
    }

    private fun sheet(xml: ByteArray, shared: List<String>): List<List<String>> {
        val p = parser(xml)
        val rows = mutableListOf<List<String>>()
        var row = sortedMapOf<Int, String>()
        var column = 0
        var type: String? = null
        val value = StringBuilder()
        var inValue = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = sortedMapOf()
                    "c" -> {
                        column = p.getAttributeValue(null, "r")?.let(::columnIndex) ?: (row.keys.lastOrNull()?.plus(1) ?: 0)
                        type = p.getAttributeValue(null, "t")
                        value.clear()
                    }
                    "v", "t" -> inValue = true
                }
                XmlPullParser.TEXT -> if (inValue) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inValue = false
                    "c" -> row[column] = if (type == "s") shared.getOrElse(value.toString().trim().toIntOrNull() ?: -1) { "" } else value.toString()
                    "row" -> rows += (0..(row.keys.maxOrNull() ?: -1)).map { row[it].orEmpty() }
                }
            }
        }
        return rows
    }

    /** "C12" → 2. */
    private fun columnIndex(ref: String): Int = ref.takeWhile(Char::isLetter).fold(0) { n, c -> n * 26 + (c.uppercaseChar() - 'A' + 1) } - 1
}
