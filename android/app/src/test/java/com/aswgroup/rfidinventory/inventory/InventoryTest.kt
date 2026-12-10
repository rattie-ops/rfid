package com.aswgroup.rfidinventory.inventory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryTest {
    private val expected = listOf(
        ExpectedItem("07501234001014", 10, "Camisetas"),
        ExpectedItem("07501234001021", 5, "Camisetas"),
        ExpectedItem("07501234002011", 20, "Jeans", "Slim\tjeans"),
        ExpectedItem("07501234003018", 4, ""),
    )

    @Test fun groupsByCategoryAndFillsWhileReading() {
        val empty = InventoryMath.progress(expected, emptyMap())
        assertEquals(listOf("Jeans", "Camisetas", "Sin categoría"), empty.categories.map { it.name })
        assertEquals(listOf(20, 15, 4), empty.categories.map { it.expected })
        assertEquals(39, empty.expected)
        assertEquals(0, empty.pct)

        val counts = mapOf("07501234001014" to 6, "07501234001021" to 6, "07501234002011" to 5, "09999999999993" to 3)
        val s = InventoryMath.progress(expected, counts, withoutEan = 2)
        val by = s.categories.associateBy { it.name }
        assertEquals(12, by["Camisetas"]!!.counted)
        assertEquals(80, by["Camisetas"]!!.pct)           // 12 of 15
        assertEquals(25, by["Jeans"]!!.pct)               // 5 of 20
        assertEquals(3, by[InventoryMath.NOT_EXPECTED]!!.counted)
        assertNull(by[InventoryMath.NOT_EXPECTED]!!.pct)
        assertEquals(2, by[InventoryMath.NO_EAN]!!.counted)
        assertEquals(17, s.counted)                       // only expected EANs
        assertEquals(44, s.pct)                           // 17 of 39
        assertEquals(InventoryMath.NO_EAN, s.categories.last().name)
    }

    @Test fun overCountPassesHundredPercent() {
        val s = InventoryMath.progress(listOf(ExpectedItem("07501234001014", 2, "A")), mapOf("07501234001014" to 3))
        assertEquals(150, s.categories.single().pct)
    }

    @Test fun savesAndLoadsExpected() {
        val back = InventoryMath.decode(InventoryMath.encode(expected))
        assertEquals(4, back.size)
        assertEquals("Slim jeans", back[2].description)
        assertEquals("Sin categoría", back[3].category)
        assertTrue(InventoryMath.decode("").isEmpty())
    }
}
