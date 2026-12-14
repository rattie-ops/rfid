package com.aswgroup.rfidinventory.print

import com.aswgroup.rfidinventory.reader.Sgtin96
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The ASW label, 5.5 cm × 3.5 cm, in two versions:
 *  - RFID: writes the tag (exact EPC given by the job) and prints the 2D code (DataMatrix).
 *  - Normal: price label only.
 *
 * Positions are in dots at 300 DPI (650 × 413) and are scaled for 203 DPI printers. Everything stays inside the
 * label with a 2 mm margin and the barcode is centered, so no per-printer correction is needed.
 *
 *   TOMMY HILFIGER                    $ 69.990
 *   WCC BLEECKER ESSENTI DESERT SK   (USD 59.99)
 *   MW0MW23485DW5 DW5   TALLA: 36 32     [2D]
 *   DESERT SKY                           0726
 *          ||||||||||||||||||||||||
 *               8720117139326
 */
object ZplGenerator {
    private const val DESIGN_DPI = 300
    private const val DM_QUALITY = 200

    /** Texts of one label, taken from the SAP article like the old app did. */
    data class Fields(
        val brand: String,
        val price1: String,
        val price2: String,
        val description: String,
        val codeColor: String,
        val size: String,
        val colorText: String,
        val date: String,
        val ean: String,
        val dataMatrix: String,
        val eanHadNonDigits: Boolean,
    )

    fun fields(item: PriceItem): Fields {
        val code = up(if (item.satnr.isNullOrBlank()) item.matnr else item.satnr).take(24)
        val color = up(item.attribute2?.takeIf { it.isNotBlank() } ?: item.fsh_mg_at2).take(12)
        return Fields(
            brand = up(item.brand_descr).take(22),
            price1 = amount(item.kbetr2)?.let { "${nz(item.konwa).ifBlank { "$" }} $it" }.orEmpty(),
            price2 = amount(item.kbetr)?.let { "${up(item.waerk).ifBlank { "$" }} $it" }.orEmpty(),
            description = productOnly(item.arktx).take(46),
            codeColor = listOf(code, color).filter { it.isNotBlank() }.joinToString(" "),
            size = nz(item.item_size ?: item.size1).take(10),
            colorText = up(item.color_text).take(24),
            date = mmYy(item.fecha) ?: SimpleDateFormat("MMyy", Locale.getDefault()).format(Date()),
            ean = (item.ean ?: "").replace("\r", "").replace("\n", "").trim(),
            dataMatrix = asciiEan12Hex(item.ean),
            eanHadNonDigits = item.eanHadNonDigits,
        )
    }

    /** RFID printer: label + the SGTIN-96 [epcHex] written on the tag. */
    fun generarZplRfid(item: PriceItem, configRfid: PrinterVisualConfig, epcHex: String): String {
        require(!item.eanHadNonDigits || !item.ean.isNullOrBlank()) { "El EAN recibido no contiene dígitos." }
        return label(fields(item), configRfid, rfidWriteFromEpc(epcHex))
    }

    /** Normal printer: price label only. */
    fun generarZplNormal(item: PriceItem, configNormal: PrinterVisualConfig): String {
        require(!item.eanHadNonDigits || !item.ean.isNullOrBlank()) { "El EAN recibido no contiene dígitos." }
        return label(fields(item), configNormal, null)
    }

    /** The label itself. [rfidBlock] = null → normal label (no tag, no 2D code). */
    fun label(f: Fields, c: PrinterVisualConfig, rfidBlock: String?): String = buildString {
        val k = c.dpi.dotsPerInch / DESIGN_DPI.toFloat()
        fun n(v: Int) = (v * k).roundToInt().coerceAtLeast(1)
        val pw = c.labelWidthDots
        val rfid = rfidBlock != null
        fun text(x: Int, y: Int, h: Int, w: Int, box: Int, align: Char, value: String) {
            if (value.isBlank()) return
            append("^FO${n(x)},${n(y)}^A0N,${n(h)},${n(w)}^FB${n(box)},1,0,$align^FH\\^FD${zplText(value)}^FS\n")
        }

        append("^XA\n^MMT\n^PW$pw\n^LL${c.labelLengthDots}\n^LS0\n^CI28\n")
        append("${c.speed.zplCommand}\n^MD${c.darkness.coerceIn(0, 30)}\n^LH0,0\n^PON\n")
        if (rfidBlock != null) append(rfidBlock)

        text(25, 22, 34, 30, 330, 'L', f.brand)
        text(355, 16, 54, 50, 270, 'R', f.price1)
        text(405, 76, 30, 28, 220, 'R', f.price2)
        text(25, 70, 26, 22, 370, 'L', f.description)
        text(25, 108, 34, 28, 300, 'L', f.codeColor)
        if (f.size.isNotBlank()) text(335, 108, 34, 28, 205, 'L', "TALLA: ${f.size}")
        text(25, 156, 26, 22, 380, 'L', f.colorText)

        val dateY = if (rfid) 184 else 150
        if (rfid && f.dataMatrix.isNotBlank()) {
            append("^FO${n(545)},${n(112)}^BXN,${if (c.dpi == PrintDpiOption.DPI_203) 3 else 4},$DM_QUALITY,0,0,1,_,1^FD${f.dataMatrix}^FS\n")
        }
        text(545, dateY, 18, 16, 80, 'L', f.date)
        // Small box next to the date: SAP sent the EAN with letters or spaces (only the digits are printed).
        if (f.eanHadNonDigits) append("^FO${n(528)},${n(dateY + 2)}^GB${n(10)},${n(10)},${n(10)}^FS\n")

        if (f.ean.isNotBlank()) {
            val module = (4 * k).roundToInt().coerceAtLeast(2)
            val height = n(118)
            val x = ((pw - code128Modules(f.ean) * module) / 2).coerceAtLeast(n(10))
            append("^BY$module,2,$height\n")
            append("^FO$x,${n(218)}^BCN,$height,N,N,N,A^FD${f.ean}^FS\n")
            append("^FO0,${n(342)}^A0N,${n(42)},${n(40)}^FB$pw,1,0,C^FH\\^FD${zplText(f.ean)}^FS\n")
        }
        append("^PQ1,0,1,Y\n^XZ")
    }

    private val PARTITION_BITS = arrayOf(
        intArrayOf(40, 4), intArrayOf(37, 7), intArrayOf(34, 10), intArrayOf(30, 14),
        intArrayOf(27, 17), intArrayOf(24, 20), intArrayOf(20, 24)
    )

    /**
     * RFID write block (same commands as the old app) with the fields of the given SGTIN-96 EPC: filter, partition,
     * company prefix, item reference and serial. With a 7-digit prefix: ^RB96,8,3,3,24,20,38 / ^FD48,1,5,...
     */
    fun rfidWriteFromEpc(epcHex: String, programPosition: String? = null): String {
        val d = requireNotNull(Sgtin96.decode(epcHex)) { "EPC no es SGTIN-96: $epcHex" }
        val partition = 12 - d.companyPrefix.length
        val bits = PARTITION_BITS[partition]
        val position = programPosition?.trim()?.uppercase()?.takeIf { it.matches(Regex("[FB]\\d{1,3}")) }
        val setup = if (position == null) "^RS8,,,3,N" else "^RS8,$position,,3,N"
        return "$setup\n^RB96,8,3,3,${bits[0]},${bits[1]},38^FS\n" +
            "^RFW,E^FD48,${d.filter},$partition,${d.companyPrefix},${d.itemReference},${d.serial}^FS\n"
    }

    /** Code 128 width in modules, as the printer encodes it in automatic mode (to center the barcode). */
    fun code128Modules(data: String): Int {
        val symbols = if (data.isNotEmpty() && data.all { it.isDigit() }) {
            if (data.length % 2 == 0) data.length / 2 else (data.length - 1) / 2 + 2   // last digit in code B (+switch)
        } else data.length
        return 11 * (1 + symbols + 1) + 13   // start + data + check + stop
    }

    // ---------------------------------------------------------------- helpers (same rules as the old app)
    private fun up(s: String?) = (s ?: "").uppercase().trim()
    private fun nz(s: String?) = s?.trim().orEmpty()
    private fun amount(raw: String?): String? = raw?.replace(Regex("\\s+"), "")?.trim()?.ifEmpty { null }
    private fun zplText(s: String) = s.replace("^", " ").replace("~", " ")

    private fun mmYy(fecha: String?): String? {
        val m = Regex("""(\d{4})-(\d{2})""").find(fecha.orEmpty().replace(" ", "")) ?: return null
        return m.groupValues[2] + m.groupValues[1].takeLast(2)
    }

    private fun productOnly(arktx: String?): String {
        val raw = nz(arktx)
        if (raw.isBlank()) return ""
        return raw.split(Regex("\\s{2,}")).first().split(",").first().trim()
    }

    /** DataMatrix content: ASCII of the first 12 digits of the EAN, in hex (as the old app). */
    private fun asciiEan12Hex(eanRaw: String?): String {
        val digits = (eanRaw ?: "").filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        val twelve = if (digits.length >= 12) digits.substring(0, 12) else digits.padStart(12, '0')
        return twelve.encodeToByteArray().joinToString("") { String.format("%02X", it) }
    }
}
