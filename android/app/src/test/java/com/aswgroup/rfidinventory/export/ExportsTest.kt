package com.aswgroup.rfidinventory.export

import com.aswgroup.rfidinventory.data.GtinQty
import com.aswgroup.rfidinventory.data.TagRow
import com.aswgroup.rfidinventory.reader.Sgtin96
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.ZipInputStream

class ExportsTest {
    private val rows = listOf(GtinQty("07501234001014", null, 5), GtinQty("17501234001011", null, 2), GtinQty(null, null, 3))

    @Test fun eanQtyStripsLeadingZeroAndKeepsGtin14() {
        val t = Exports.eanQty(rows, includeNoEan = true)
        assertEquals(listOf(listOf("7501234001014", 5), listOf("17501234001011", 2), listOf("SIN_EAN", 3)), t.rows)
        assertEquals(2, Exports.eanQty(rows, includeNoEan = false).rows.size)
    }

    @Test fun csvFormat() {
        val csv = String(Exports.csv(Table("x", listOf("EAN", "QTY"), listOf(listOf("750,1", 2)))))
        assertEquals("EAN,QTY\r\n\"750,1\",2\r\n", csv)
    }

    @Test fun xlsxHasAllParts() {
        val bytes = Xlsx.write(Exports.eanQty(rows, true))
        val names = mutableListOf<String>()
        ZipInputStream(bytes.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { names += e.name; e = z.nextEntry } }
        assertTrue(names.containsAll(listOf("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/styles.xml")))
        assertEquals("AB", Xlsx.col(27))
    }

    private val at = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 16, 14, 30, 5) }.time

    @Test fun emptyNameBecomesRfidEanPlusDate() {
        assertEquals("rfid_ean_20261216_143005", Exports.autoSessionName(at))
        assertEquals("rfid_ean_20261216_143005.csv", Exports.fileName("rfid_ean_20261216_143005", ExportKind.EAN, at))
        assertEquals("rfid_ean_20261216_143005_detalle.csv", Exports.fileName("rfid_ean_20261216_143005", ExportKind.EAN_DETAIL, at))
    }

    @Test fun typedNameGetsExportDate() {
        assertEquals("Lectura_piso_20261216_143005.csv", Exports.fileName("Lectura piso", ExportKind.EAN, at))
        assertEquals("rfid_ean_20261216_143005.csv", Exports.fileName("  ", ExportKind.EAN, at))
    }

    @Test fun detailHasOneRowPerTag() {
        val epc = Sgtin96.encode("07501234001014", 7, 1L)
        val tags = listOf(
            TagRow(sessionId = 1, epc = epc, gtin = "07501234001014", zoneId = null, zoneCode = null, rssi = -50, firstSeen = at.time),
            TagRow(sessionId = 1, epc = "E2801190200052F3ABCD0001", gtin = null, zoneId = null, zoneCode = null, rssi = -60, firstSeen = at.time),
        )
        val t = Exports.eanDetail(tags, includeNoEan = false)
        assertEquals(listOf("EAN", "UID", "SERIAL", "FECHA_LECTURA"), t.headers)
        assertEquals(listOf(listOf("7501234001014", epc, "1", "2026-12-16 14:30:05")), t.rows)
        assertEquals("SIN_EAN", Exports.eanDetail(tags, includeNoEan = true).rows[1][0])
    }
}
