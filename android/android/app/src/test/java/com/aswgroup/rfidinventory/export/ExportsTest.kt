package com.aswgroup.rfidinventory.export

import com.aswgroup.rfidinventory.data.GtinQty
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
}
