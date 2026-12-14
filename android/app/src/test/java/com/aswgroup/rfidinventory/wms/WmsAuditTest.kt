package com.aswgroup.rfidinventory.wms

import com.aswgroup.rfidinventory.reader.Sgtin96
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WmsAuditTest {
    private val page = """{"result_count":3,"page_count":1,"page_nbr":1,"next_page":null,"previous_page":null,
        "results":[
          {"item_id__code":"POL-SLIM-M","item_id__barcode":"7501234001021","curr_qty":"10.000"},
          {"item_id__code":"POL-SLIM-M","item_id__barcode":"7501234001021","curr_qty":2},
          {"item_id__code":"TEN-40","item_id__barcode":"12345678905","curr_qty":6.0}
        ]}"""

    @Test fun parsesAndAddsLinesOfTheSameEan() {
        val p = WmsClient.parsePage(page)
        assertNull(p.next)
        val lines = WmsClient.aggregate(p.rows)
        assertEquals(2, lines.size)
        assertEquals("7501234001021", lines[0].ean)
        assertEquals(12, lines[0].qty)
        assertEquals("POL-SLIM-M", lines[0].items)
        assertEquals("0012345678905", lines[1].ean)        // zeros stripped by the WMS: completed, same GTIN as the tag
        assertEquals(6, lines[1].qty)
    }

    @Test fun readsNextPageAndPositionalLists() {
        val p = WmsClient.parsePage("""{"results":[["A1","7501234001021","3"]],"next_page":"https://x/wms/lgfapi/v10/entity/inventory/?page=2"}""")
        assertEquals("https://x/wms/lgfapi/v10/entity/inventory/?page=2", p.next)
        assertEquals(3.0, p.rows[0].qty, 0.0)
        assertEquals(0, WmsClient.parsePage("[]").rows.size)
    }

    @Test fun countsEachEpcOnceAndSeparatesOtherBoxes() {
        val lines = WmsClient.aggregate(WmsClient.parsePage(page).rows)
        val c = AuditCounter(lines)
        val a1 = Sgtin96.encode("7501234001021", 7, 1)
        val a2 = Sgtin96.encode("7501234001021", 7, 2)
        val b1 = Sgtin96.encode("00012345678905", 7, 9)
        val other = Sgtin96.encode("7501234001038", 7, 1)
        assertTrue(c.add(listOf(a1, a2, a1.lowercase(), b1, other, "E2801170000002ABCDEF0123")))
        assertFalse(c.add(listOf(a1)))                        // same EPC again: not counted
        val r = c.apply(lines)
        assertEquals(2, r[0].read)
        assertEquals(1, r[1].read)
        assertEquals(1, c.notInLpn["7501234001038"])
        assertEquals(1, c.withoutEan)
        c.clear()
        assertEquals(0, c.apply(lines)[0].read)
    }

    @Test fun lineStates() {
        assertTrue(AuditLine("k", "e", "i", 4, 4).done)
        assertEquals(1, AuditLine("k", "e", "i", 4, 5).over)
        assertFalse(AuditLine("k", "e", "i", 4, 3).done)
    }
}
