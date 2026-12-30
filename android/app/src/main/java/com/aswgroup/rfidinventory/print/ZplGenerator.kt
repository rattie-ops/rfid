package com.aswgroup.rfidinventory.print

import com.aswgroup.rfidinventory.reader.Sgtin96
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The ASW labels (same design as the web templates), in dots at 300 DPI and scaled for 203 DPI printers:
 *  - RFID 5.4 × 3.3 cm (638 × 390): writes the tag (exact EPC given by the job) and prints the 2D code (DataMatrix).
 *  - Normal 5.7 × 3.2 cm (673 × 378): price label only.
 * 2 mm margin on both sides, thin barcode (module 3) centered by the app.
 *
 *   TOMMY HILFIGER                    $ 69.990
 *   WCC BLEECKER ESSENTI DESERT SK     USD 59.99
 *   MW0MW23485DW5 DW5   Size 36 32       [2D]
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

    /** Positions (300 DPI dots) of one label design. */
    private class Layout(
        val brandBox: Int, val price1X: Int, val price2X: Int, val descBox: Int, val codeBox: Int,
        val sizeX: Int, val sizeBox: Int, val colorBox: Int,
        val dateX: Int, val dateY: Int, val dateBox: Int, val dateAlign: Char, val dmX: Int, val dmY: Int,
        val barcodeY: Int, val numberY: Int,
    )

    private val NORMAL = Layout(
        brandBox = 330, price1X = 378, price2X = 428, descBox = 390, codeBox = 320, sizeX = 360, sizeBox = 288, colorBox = 420,
        dateX = 568, dateY = 142, dateBox = 80, dateAlign = 'R', dmX = 0, dmY = 0, barcodeY = 190, numberY = 320,
    )
    private val RFID = Layout(
        brandBox = 310, price1X = 343, price2X = 393, descBox = 360, codeBox = 300, sizeX = 330, sizeBox = 205, colorBox = 400,
        dateX = 549, dateY = 178, dateBox = 64, dateAlign = 'L', dmX = 549, dmY = 108, barcodeY = 202, numberY = 332,
    )

    /** The label itself. [rfidBlock] = null → normal label (no tag, no 2D code). */
    fun label(f: Fields, config: PrinterVisualConfig, rfidBlock: String?): String = buildString {
        val rfid = rfidBlock != null
        // The label size follows the design (RFID or normal).
        val c = if (config.rfid == rfid && config.labelSize.rfid == rfid) config
            else config.copy(rfid = rfid, labelSize = LabelSizeOption.default(rfid))
        val k = c.dpi.dotsPerInch / DESIGN_DPI.toFloat()
        fun n(v: Int) = (v * k).roundToInt().coerceAtLeast(1)
        val pw = c.labelWidthDots
        val l = if (rfid) RFID else NORMAL
        fun text(x: Int, y: Int, h: Int, w: Int, box: Int, align: Char, value: String) {
            if (value.isBlank()) return
            append("^FO${n(x)},${n(y)}^A0N,${n(h)},${n(w)}^FB${n(box)},1,0,$align^FH\\^FD${zplText(value)}^FS\n")
        }

        // No ^LS (label shift): it would reset the printer's "Left Position" on every label.
        // Print width 750 (6.35 cm at 300 DPI), wider than the label: the liner has ~5 mm before the label and the
        // printer's Left Position (-50) moves the design onto the label; a print width equal to the label cut its right side.
        // The design itself stays centered on the real label width (pw).
        append("^XA\n^MMT\n^PW${n(750)}\n^LL${c.labelLengthDots}\n^CI28\n")
        append("${c.speed.zplCommand}\n^MD${c.darkness.coerceIn(0, 30)}\n^LH0,0\n^PON\n")
        if (rfidBlock != null) append(rfidBlock)

        text(25, 16, 34, 30, l.brandBox, 'L', f.brand)
        text(l.price1X, 12, 54, 50, 270, 'R', f.price1)
        text(l.price2X, 70, 30, 28, 220, 'R', f.price2)
        text(25, 62, 26, 22, l.descBox, 'L', f.description)
        text(25, 98, 34, 28, l.codeBox, 'L', f.codeColor)
        if (f.size.isNotBlank()) text(l.sizeX, 98, 34, 28, l.sizeBox, 'L', "Size ${f.size}")
        text(25, 140, 26, 22, l.colorBox, 'L', f.colorText)

        if (rfid && f.dataMatrix.isNotBlank()) {
            append("^FO${n(l.dmX)},${n(l.dmY)}^BXN,${if (c.dpi == PrintDpiOption.DPI_203) 3 else 4},$DM_QUALITY,0,0,1,_,1^FD${f.dataMatrix}^FS\n")
        }
        text(l.dateX, l.dateY, 18, 16, l.dateBox, l.dateAlign, f.date)
        // Small box next to the date: SAP sent the EAN with letters or spaces (only the digits are printed).
        if (f.eanHadNonDigits) append("^FO${n(l.dateX - 16)},${n(l.dateY + 2)}^GB${n(10)},${n(10)},${n(10)}^FS\n")

        if (f.ean.isNotBlank()) {
            val module = (3 * k).roundToInt().coerceAtLeast(2)
            val height = n(124)
            val x = ((pw - code128Modules(f.ean) * module) / 2).coerceAtLeast(n(10))
            append("^BY$module,2,$height\n")
            append("^FO$x,${n(l.barcodeY)}^BCN,$height,N,N,N,A^FD${f.ean}^FS\n")
            append("^FO0,${n(l.numberY)}^A0N,${n(34)},${n(28)}^FB$pw,1,0,C^FH\\^FD${zplText(f.ean)}^FS\n")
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