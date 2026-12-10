package com.aswgroup.rfidinventory.reader

import java.math.BigInteger

/**
 * GS1 SGTIN-96 (EPC Tag Data Standard).
 *
 *   header(8)=0x30 | filter(3) | partition(3) | company prefix(M) | item reference(N) | serial(38)
 *
 * The item reference field starts with the GTIN *indicator digit*, which goes to the FRONT of the GTIN-14:
 *   GTIN-14 = indicator + company prefix + rest of item reference + check digit
 * EAN-13 = GTIN-14 without its leading 0 (only when the indicator is 0).
 */
object Sgtin96 {
    // partition -> company prefix bits, digits, item reference bits, digits (digits always sum to 13)
    private val PARTITIONS = arrayOf(
        intArrayOf(40, 12, 4, 1), intArrayOf(37, 11, 7, 2), intArrayOf(34, 10, 10, 3),
        intArrayOf(30, 9, 14, 4), intArrayOf(27, 8, 17, 5), intArrayOf(24, 7, 20, 6),
        intArrayOf(20, 6, 24, 7),
    )
    private const val MAX_SERIAL = (1L shl 38) - 1

    data class Decoded(
        val epc: String,
        val gtin14: String,
        val companyPrefix: String,
        val itemReference: String,
        val serial: Long,
        val filter: Int,
    ) {
        /** 13-digit EAN when the indicator digit is 0, else null (case/pack GTIN-14). */
        val ean13: String? get() = if (gtin14.startsWith("0")) gtin14.substring(1) else null
        /** What to show/export as "EAN": EAN-13 when possible, otherwise the full GTIN-14. */
        val ean: String get() = ean13 ?: gtin14
    }

    fun checkDigit(body: String): Int {
        var sum = 0
        for (i in body.indices) {
            val d = body[body.length - 1 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        return (10 - sum % 10) % 10
    }

    /**
     * Returns the GTIN-14 for a code of 8 to 14 digits, or null if the check digit is wrong.
     * Leading zeros are added as needed, so codes whose zeros were stripped by another system
     * (e.g. 11 or 12 digits instead of 13) are accepted: padding with zeros never changes the check digit.
     */
    fun normalizeGtin(code: String): String? {
        val d = code.trim()
        if (d.length !in 8..14 || !d.all { it.isDigit() }) return null
        val g = d.padStart(14, '0')
        return if (checkDigit(g.substring(0, 13)) == g[13] - '0') g else null
    }

    fun isValidGtin(code: String): Boolean = normalizeGtin(code) != null

    /** EAN-13 to show the user: GTIN-14 without its leading 0, or the GTIN-14 for case codes. */
    fun displayEan(gtin14: String): String = if (gtin14.startsWith("0")) gtin14.substring(1) else gtin14

    /** Returns null when the EPC is not a valid SGTIN-96. */
    fun decode(epcHex: String): Decoded? {
        val clean = epcHex.trim().replace(" ", "").uppercase()
        if (clean.length < 24 || !clean.substring(0, 24).all { it in "0123456789ABCDEF" }) return null
        val v = BigInteger(clean.substring(0, 24), 16)
        if (v.shiftRight(88).toInt() != 0x30) return null
        val filter = v.shiftRight(85).toInt() and 7
        val partition = v.shiftRight(82).toInt() and 7
        if (partition > 6) return null
        val p = PARTITIONS[partition]
        val cpVal = v.shiftRight(38 + p[2]).and(mask(p[0]))
        val irVal = v.shiftRight(38).and(mask(p[2]))
        val cp = cpVal.toString()
        val ir = irVal.toString()
        if (cp.length > p[1] || ir.length > p[3]) return null  // field value too large for its digits
        val cpS = cp.padStart(p[1], '0')
        val irS = ir.padStart(p[3], '0')
        val body = irS.substring(0, 1) + cpS + irS.substring(1)
        val gtin14 = body + checkDigit(body)
        val serial = v.and(BigInteger.valueOf(MAX_SERIAL)).toLong()
        return Decoded(clean.substring(0, 24), gtin14, cpS, irS, serial, filter)
    }

    /** Builds a 24-hex-char SGTIN-96 EPC from a GTIN (8/12/13/14 digits), the GS1 company prefix length (6..12) and a serial. */
    fun encode(gtin: String, companyPrefixLength: Int, serial: Long, filter: Int = 1): String {
        val g = requireNotNull(normalizeGtin(gtin)) { "GTIN inválido: $gtin" }
        require(companyPrefixLength in 6..12) { "Largo de prefijo debe ser 6..12" }
        require(serial in 0..MAX_SERIAL) { "Serial fuera de rango" }
        val partition = 12 - companyPrefixLength
        val p = PARTITIONS[partition]
        val cp = BigInteger(g.substring(1, 1 + companyPrefixLength))
        val ir = BigInteger(g.substring(0, 1) + g.substring(1 + companyPrefixLength, 13))
        var v = BigInteger.valueOf(0x30L)
        v = v.shiftLeft(3).or(BigInteger.valueOf(filter.toLong()))
        v = v.shiftLeft(3).or(BigInteger.valueOf(partition.toLong()))
        v = v.shiftLeft(p[0]).or(cp)
        v = v.shiftLeft(p[2]).or(ir)
        v = v.shiftLeft(38).or(BigInteger.valueOf(serial))
        return v.toString(16).uppercase().padStart(24, '0')
    }

    /**
     * Hex mask selecting header + partition + company prefix + item reference (bits 0-57), ignoring the
     * filter value and the serial: with an EPC encoded with serial 0 it matches every unit of one GTIN.
     */
    fun productMask(): String {
        var v = BigInteger.ZERO
        for (i in 0 until 58) if (i < 8 || i > 10) v = v.setBit(95 - i)
        return v.toString(16).uppercase().padStart(24, '0')
    }

    private fun mask(bits: Int): BigInteger = BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
}
