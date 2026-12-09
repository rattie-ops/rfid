package com.aswgroup.rfidinventory.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Sgtin96Test {
    // GS1 TDS reference: urn:epc:id:sgtin:0614141.812345.6789, filter 3
    private val gs1Epc = "3074257BF7194E4000001A85"

    @Test fun decodesGs1ReferenceVector() {
        val d = Sgtin96.decode(gs1Epc)!!
        assertEquals("80614141123458", d.gtin14)
        assertEquals("0614141", d.companyPrefix)
        assertEquals("812345", d.itemReference)
        assertEquals(6789L, d.serial)
        assertEquals(3, d.filter)
        assertNull(d.ean13)                       // indicator 8 -> not an EAN-13
        assertEquals("80614141123458", d.ean)
    }

    @Test fun encodesGs1ReferenceVector() {
        assertEquals(gs1Epc, Sgtin96.encode("80614141123458", 7, 6789, filter = 3))
    }

    // The previous app returned wrong EANs for these prefix lengths.
    @Test fun roundTripsEveryPrefixLength() {
        for (len in 6..12) {
            val epc = Sgtin96.encode("7501234001014", len, 42)
            val d = Sgtin96.decode(epc)!!
            assertEquals("prefix length $len", "7501234001014", d.ean13)
            assertEquals(42L, d.serial)
        }
    }

    @Test fun keepsIndicatorDigitInFront() {
        val epc = Sgtin96.encode("17501234001011", 7, 1)
        assertEquals("17501234001011", Sgtin96.decode(epc)!!.gtin14)
    }

    @Test fun knownEpcFromBackendMatches() {
        // Same value produced by backend/app/epc.py encode_sgtin96('07501234001014', 7, 42)
        assertEquals("3035C9D6C80019400000002A", Sgtin96.encode("07501234001014", 7, 42))
    }

    @Test fun rejectsNonSgtin() {
        assertNull(Sgtin96.decode("E28011700000020A1B2C3D4E"))
        assertNull(Sgtin96.decode("1234"))
        assertNull(Sgtin96.decode("ZZZZZZZZZZZZZZZZZZZZZZZZ"))
    }

    @Test fun validatesGtins() {
        assertTrue(Sgtin96.isValidGtin("7501234001014"))
        assertFalse(Sgtin96.isValidGtin("7501234001015"))
        assertTrue(Sgtin96.isValidGtin("012345678905"))
    }

    @Test fun productMaskCoversHeaderPartitionPrefixAndItemOnly() {
        assertEquals("FF1FFFFFFFFFFFC000000000", Sgtin96.productMask())
    }

    @Test fun addsMissingLeadingZeros() {
        // UPC-A 012345678905 with its leading zero stripped by another system -> 11 digits
        assertEquals("00012345678905", Sgtin96.normalizeGtin("12345678905"))
        assertEquals("00012345678905", Sgtin96.normalizeGtin("012345678905"))
        assertEquals("00012345678905", Sgtin96.normalizeGtin("0012345678905"))
        assertEquals("0012345678905", Sgtin96.displayEan(Sgtin96.normalizeGtin("12345678905")!!))
        assertNull(Sgtin96.normalizeGtin("12345678906"))      // wrong check digit
        assertNull(Sgtin96.normalizeGtin("1234567"))          // too short
        assertEquals(Sgtin96.encode("012345678905", 6, 5), Sgtin96.encode("12345678905", 6, 5))
    }
}
