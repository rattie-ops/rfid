package com.aswgroup.rfidinventory.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanRulesTest {
    @Test fun removesAllLeadingZeros() {
        assertEquals("12345678905", cleanScan("0012345678905", true))
        assertEquals("8720117139326", cleanScan(" 8720117139326\n", true))
        assertEquals("LPN0004587212", cleanScan("LPN0004587212", true))   // letters first: unchanged
        assertEquals("0", cleanScan("000", true))
    }

    @Test fun keepsZerosWhenTheRuleIsOff() {
        assertEquals("0012345678905", cleanScan("0012345678905", false))
    }
}
