package com.aswgroup.rfidinventory.export

import com.aswgroup.rfidinventory.data.GtinQty
import com.aswgroup.rfidinventory.data.TagRow
import com.aswgroup.rfidinventory.reader.Sgtin96
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A table to export: header + rows. Numbers stay numeric in Excel; EANs are text (keeps leading zeros). */
data class Table(val sheetName: String, val headers: List<String>, val rows: List<List<Any?>>)

enum class ExportKind(val label: String, val fileTag: String) {
    EAN_QTY("EAN + cantidad", "EAN_QTY"),
    ZONE_EAN_QTY("Zona + EAN + cantidad", "ZONA_EAN_QTY"),
    EPC_DETAIL("Detalle por etiqueta (EPC)", "DETALLE_EPC"),
}

enum class ExportFormat(val ext: String, val mime: String) {
    CSV("csv", "text/csv"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
}

object Exports {
    const val NO_EAN = "SIN_EAN"

    private fun ean(gtin: String?): String = when {
        gtin == null -> NO_EAN
        gtin.startsWith("0") -> gtin.substring(1)
        else -> gtin
    }

    fun eanQty(rows: List<GtinQty>, includeNoEan: Boolean): Table = Table(
        "Inventario", listOf("EAN", "QTY"),
        rows.filter { includeNoEan || it.gtin != null }.map { listOf(ean(it.gtin), it.qty) },
    )

    fun zoneEanQty(rows: List<GtinQty>, includeNoEan: Boolean): Table = Table(
        "Inventario", listOf("ZONA", "EAN", "QTY"),
        rows.filter { includeNoEan || it.gtin != null }.map { listOf(it.zoneCode ?: "", ean(it.gtin), it.qty) },
    )

    fun epcDetail(tags: List<TagRow>): Table {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return Table(
            "Etiquetas", listOf("EPC", "GTIN14", "EAN", "SERIAL", "ZONA", "RSSI", "PRIMERA_LECTURA"),
            tags.map { t ->
                val d = Sgtin96.decode(t.epc)
                listOf(t.epc, d?.gtin14 ?: "", d?.ean ?: NO_EAN, d?.serial?.toString() ?: "", t.zoneCode ?: "", t.rssi, fmt.format(Date(t.firstSeen)))
            },
        )
    }

    fun csv(t: Table): ByteArray {
        val sb = StringBuilder()
        sb.append(t.headers.joinToString(",") { esc(it) }).append("\r\n")
        t.rows.forEach { r -> sb.append(r.joinToString(",") { esc(it?.toString() ?: "") }).append("\r\n") }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun esc(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun bytes(t: Table, f: ExportFormat): ByteArray = if (f == ExportFormat.CSV) csv(t) else Xlsx.write(t)

    fun fileName(sessionName: String, kind: ExportKind, f: ExportFormat, now: Date = Date()): String {
        val safe = sessionName.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').take(40).ifEmpty { "conteo" }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        return "${safe}_${kind.fileTag}_$ts.${f.ext}"
    }
}

/** Minimal, dependency-free .xlsx writer (one sheet, bold header, frozen first row). */
object Xlsx {
    fun write(t: Table): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, body: String) {
                z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray(Charsets.UTF_8)); z.closeEntry()
            }
            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", ROOT_RELS)
            put("xl/workbook.xml", workbook(t.sheetName))
            put("xl/_rels/workbook.xml.rels", WORKBOOK_RELS)
            put("xl/styles.xml", STYLES)
            put("xl/worksheets/sheet1.xml", sheet(t))
        }
        return out.toByteArray()
    }

    fun col(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) { val m = (n - 1) % 26; sb.insert(0, ('A' + m)); n = (n - 1) / 26 }
        return sb.toString()
    }

    private fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun cell(ref: String, v: Any?, style: Int = 0): String {
        val s = if (style > 0) " s=\"$style\"" else ""
        return when (v) {
            null -> ""
            is Number -> "<c r=\"$ref\"$s><v>$v</v></c>"
            else -> "<c r=\"$ref\" t=\"inlineStr\"$s><is><t xml:space=\"preserve\">${x(v.toString())}</t></is></c>"
        }
    }

    private fun sheet(t: Table): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        sb.append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>")
        sb.append("<cols>")
        t.headers.forEachIndexed { i, h ->
            val w = maxOf(h.length, t.rows.take(200).maxOfOrNull { (it.getOrNull(i)?.toString() ?: "").length } ?: 0) + 3
            sb.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${w.coerceIn(8, 40)}\" customWidth=\"1\"/>")
        }
        sb.append("</cols><sheetData>")
        sb.append("<row r=\"1\">")
        t.headers.forEachIndexed { i, h -> sb.append(cell("${col(i)}1", h, 1)) }
        sb.append("</row>")
        t.rows.forEachIndexed { ri, r ->
            val rn = ri + 2
            sb.append("<row r=\"$rn\">")
            r.forEachIndexed { ci, v -> sb.append(cell("${col(ci)}$rn", v)) }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun workbook(name: String) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets><sheet name=\"${x(name.take(31))}\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"

    private const val CONTENT_TYPES =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "</Types>"

    private const val ROOT_RELS =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
            "</Relationships>"

    private const val WORKBOOK_RELS =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
            "</Relationships>"

    private const val STYLES =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
            "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F3864\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
            "</styleSheet>"
}
