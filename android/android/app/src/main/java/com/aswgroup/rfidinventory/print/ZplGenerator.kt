package com.aswgroup.rfidinventory.print

import com.aswgroup.rfidinventory.reader.Sgtin96
import java.math.BigInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class CurrencyStyle { AUTO, RD_PESO, GUATEMALA_Q, HONDURAS_LPS, CLP, UYU, USD, SYMBOL_LEFT }
enum class EpcMode { ASCII_EAN12, ASCII_SERIAL_PLUS_CODE, SGTIN96 }
enum class RfidWriteStyle { WebCompat, ZebraStrict }

object ZplGenerator {
    private const val DESIGN_DPI = 300
    private const val RFID_COMPANY_PREFIX_LENGTH = 7
    private const val RFID_PARTITION = 5

    private const val PRINT_ROTATED_180 = false
    private fun printOrientationZpl(): String = if (PRINT_ROTATED_180) "^POI" else "^PON"

    private const val INVERT_PRINT = false
    private fun ORI(): String = if (INVERT_PRINT) "I" else "N"

    private const val DM_QUALITY = 200
    private const val DOUBLE_LABEL_COLUMNS = 2
    private const val DOUBLE_LABEL_ROWS = 4
    private const val DOUBLE_LABEL_CAPACITY = DOUBLE_LABEL_COLUMNS * DOUBLE_LABEL_ROWS
    private const val DOUBLE_FIRST_COLUMN_EXTRA_X = -50
    private const val DOUBLE_SECOND_COLUMN_EXTRA_X = 60
    private const val DOUBLE_COLUMNS_EXTRA_PRINT_WIDTH = DOUBLE_SECOND_COLUMN_EXTRA_X

    private data class PreparedLabel(
        val orientation: String,
        val brand: String,
        val barcode: String,
        val eanHadNonDigits: Boolean,
        val dateToPrint: String,
        val price1: String,
        val price2: String,
        val descLine2: String,
        val productColor: String,
        val sizeLabel: String,
        val line3: String,
        val colorText: String,
        val rfidWriteBlock: String,
        val dataMatrixHex: String
    )

    /**
     * The Panama price area was originally designed for a one-character
     * currency symbol (for example "$ 59.990").  A currency code such as DOP
     * must be rendered independently so it cannot collide with the amount.
     */
    private data class PanamaPriceParts(
        val currencyCode: String?,
        val amount: String
    )

    private data class Sgtin96Fields(
        val codeBars: String,
        val gtin14: String,
        val companyPrefix: String,
        val itemReference: String,
        val serial: Long
    )

    data class RfidPrintMetadata(
        val epcHex: String,
        val gtin14: String,
        val serial: Long
    )

    private fun up(s: String?) = (s ?: "").uppercase().trim()
    private fun nz(s: String?) = s?.trim().orEmpty()

    private fun trimTo(text: String, maxLen: Int): String {
        val t = text.trim()
        return if (t.length <= maxLen) t else t.take(maxLen)
    }

    private fun sapBarcodeValue(item: PriceItem): String {
        return (item.ean ?: "")
            .replace("\r", "")
            .replace("\n", "")
            .trim()
    }

    private fun mmYyFromFechaNoSlash(fecha: String?): String? {
        if (fecha.isNullOrBlank()) return null
        val clean = fecha.replace(" ", "")
        val m = Regex("""(\d{4})-(\d{2})""").find(clean) ?: return null
        val yy = m.groupValues[1].takeLast(2)
        val mm = m.groupValues[2]
        return "$mm$yy"
    }

    private fun printMonthYearNowNoSlash(): String =
        SimpleDateFormat("MMyy", Locale.getDefault()).format(Date())

    private fun cleanAmount(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace(Regex("\\s+"), "").trim()
    }

    private fun price1Konwa(item: PriceItem): String {
        val amount = cleanAmount(item.kbetr2)
        if (amount.isBlank()) return ""
        val k = nz(item.konwa).ifBlank { "${'$'}" }
        return "$k $amount"
    }

    private fun price2Waerk(item: PriceItem): String {
        val amount = cleanAmount(item.kbetr)
        if (amount.isBlank()) return ""
        val w = up(item.waerk).ifBlank { "${'$'}" }
        return "$w $amount"
    }

    private fun splitPanamaPrice(value: String): PanamaPriceParts {
        val match = Regex("^([A-Z]{2,5})\\s+(.+)$").matchEntire(value.trim())
            ?: return PanamaPriceParts(currencyCode = null, amount = value)
        return PanamaPriceParts(
            currencyCode = match.groupValues[1],
            amount = match.groupValues[2].trim()
        )
    }

    private fun line2ProductOnly(arktx: String?): String {
        val raw = nz(arktx)
        if (raw.isBlank()) return ""
        val first = raw.split(Regex("\\s{2,}")).firstOrNull().orEmpty()
        val noComma = first.split(",").firstOrNull().orEmpty()
        return noComma.trim()
    }

    private fun asciiToHexPadded(text: String, totalHexLen: Int = 24): String {
        val bytes = text.encodeToByteArray()
        val hex = buildString(bytes.size * 2) {
            for (b in bytes) append(String.format("%02X", b))
        }
        return when {
            hex.length == totalHexLen -> hex
            hex.length > totalHexLen -> hex.substring(0, totalHexLen)
            else -> hex.padEnd(totalHexLen, '0')
        }
    }

    private fun asciiEan12Hex(eanRaw: String?): String {
        val digits = (eanRaw ?: "").filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        val twelve = when {
            digits.length >= 13 -> digits.substring(0, 12)
            digits.length >= 12 -> digits.substring(0, 12)
            else -> digits.padStart(12, '0')
        }
        return asciiToHexPadded(twelve, 24)
    }

    private fun asciiSerialPlusCode(serial: Long, code: String): String {
        val tail = code.filter { it.isLetterOrDigit() }.takeLast(6)
        val plain = serial.toString() + tail
        return asciiToHexPadded(plain, 24)
    }

    private fun sgtinFrom(item: PriceItem, serial: Long, companyPrefixDigits: Int): String {
        val ean = item.ean?.filter { it.isDigit() }.orEmpty()
        if (ean.isBlank()) return ""
        return try {
            Sgtin96.encode(ean, companyPrefixDigits, serial)
        } catch (_: Exception) {
            ""
        }
    }

    private fun buildEpcHex(
        mode: EpcMode,
        item: PriceItem,
        serial: Long,
        companyPrefixDigits: Int
    ): String = when (mode) {
        EpcMode.ASCII_EAN12 -> asciiEan12Hex(item.ean)
        EpcMode.ASCII_SERIAL_PLUS_CODE -> asciiSerialPlusCode(serial, item.ean ?: item.satnr ?: "")
        EpcMode.SGTIN96 -> sgtinFrom(item, serial, companyPrefixDigits)
    }

    private fun gtin14FromCodeBars(codeBarsRaw: String?): String? {
        val digits = codeBarsRaw.orEmpty().filter { it.isDigit() }
        return if (digits.length in 8..14) digits.padStart(14, '0') else null
    }

    private fun sgtin96FieldsFrom(codeBarsRaw: String?, serial: Long): Sgtin96Fields? {
        val codeBars = (codeBarsRaw ?: "").filter { it.isDigit() }
        val gtin14 = gtin14FromCodeBars(codeBars) ?: return null
        if (serial <= 0L || serial > 274877906943L) return null

        val withoutCheck = gtin14.dropLast(1)
        if (withoutCheck.length != 13) return null

        val indicator = withoutCheck.substring(0, 1)
        val companyPrefix = withoutCheck.substring(1, 1 + RFID_COMPANY_PREFIX_LENGTH)
        val itemReferenceBody = withoutCheck.substring(1 + RFID_COMPANY_PREFIX_LENGTH)
        val itemReference = indicator + itemReferenceBody

        return Sgtin96Fields(
            codeBars = codeBars,
            gtin14 = gtin14,
            companyPrefix = companyPrefix,
            itemReference = itemReference,
            serial = serial
        )
    }

    private fun rfidWriteChileCompat(
        fields: Sgtin96Fields,
        programPosition: String? = null
    ): String {
        val position = programPosition?.trim()?.uppercase()
            ?.takeIf { it.matches(Regex("[FB]\\d{1,3}")) }
        val rfidSetup = if (position == null) {
            "^RS8,,,3,N"
        } else {
            "^RS8,$position,,3,N"
        }
        return """
$rfidSetup
^RB96,8,3,3,24,20,38^FS
^RFW,E^FD48,1,$RFID_PARTITION,${fields.companyPrefix},${fields.itemReference},${fields.serial}^FS
""".trimIndent() + "\n"
    }

    private val PARTITION_BITS = arrayOf(
        intArrayOf(40, 4), intArrayOf(37, 7), intArrayOf(34, 10), intArrayOf(30, 14),
        intArrayOf(27, 17), intArrayOf(24, 20), intArrayOf(20, 24)
    )

    /**
     * Same ^RS / ^RB / ^RFW,E block as the old app, but with the fields taken from a given SGTIN-96 EPC
     * (filter, partition, company prefix, item reference and serial). With a 7-digit prefix it is
     * identical to the old block: ^RB96,8,3,3,24,20,38 and ^FD48,1,5,...
     */
    fun rfidWriteFromEpc(epcHex: String, programPosition: String? = null): String {
        val d = requireNotNull(Sgtin96.decode(epcHex)) { "EPC no es SGTIN-96: $epcHex" }
        val partition = 12 - d.companyPrefix.length
        val bits = PARTITION_BITS[partition]
        val position = programPosition?.trim()?.uppercase()
            ?.takeIf { it.matches(Regex("[FB]\\d{1,3}")) }
        val rfidSetup = if (position == null) "^RS8,,,3,N" else "^RS8,$position,,3,N"
        return """
$rfidSetup
^RB96,8,3,3,${bits[0]},${bits[1]},38^FS
^RFW,E^FD48,${d.filter},$partition,${d.companyPrefix},${d.itemReference},${d.serial}^FS
""".trimIndent() + "\n"
    }

    private fun sgtin96HexFromFields(fields: Sgtin96Fields): String {
        var value = BigInteger.ZERO

        fun append(raw: Long, bits: Int) {
            value = value.shiftLeft(bits).or(BigInteger.valueOf(raw))
        }

        append(0x30, 8)
        append(0, 3)
        append(RFID_PARTITION.toLong(), 3)
        append(fields.companyPrefix.toLongOrNull() ?: 0L, 24)
        append(fields.itemReference.toLongOrNull() ?: 0L, 20)
        append(fields.serial.coerceIn(1L, 274877906943L), 38)

        return value.toString(16).uppercase().padStart(24, '0')
    }

    fun rfidMetadataFor(
        item: PriceItem,
        serial: Long,
        companyPrefixDigits: Int = RFID_COMPANY_PREFIX_LENGTH
    ): RfidPrintMetadata {
        val fields = sgtin96FieldsFrom(item.ean, serial)
        val gtin14 = fields?.gtin14 ?: gtin14FromCodeBars(item.ean).orEmpty()
        val epcHex = fields?.let { sgtin96HexFromFields(it) }
            ?: sgtinFrom(item, serial, companyPrefixDigits)

        return RfidPrintMetadata(
            epcHex = epcHex,
            gtin14 = gtin14,
            serial = serial
        )
    }

    private fun dot(base: Int, config: PrinterVisualConfig): Int =
        (base * config.dpi.dotsPerInch / DESIGN_DPI.toFloat()).roundToInt()

    private fun x(base: Int, config: PrinterVisualConfig): Int = dot(base + config.offsetX, config)

    private fun y(base: Int, config: PrinterVisualConfig): Int = dot(base + config.offsetY, config)

    private fun StringBuilder.appendEanCorrectionMark(
        p: PreparedLabel, config: PrinterVisualConfig, dateX: Int, dateY: Int,
        originX: Int = 0, originY: Int = 0
    ) {
        if (!p.eanHadNonDigits) return
        val size = s(6, config)
        append("^FO${originX + x(dateX - 14, config)},${originY + y(dateY + 4, config)}^GB$size,$size,$size^FS\n")
    }

    private fun doubleColumnOriginX(column: Int, config: PrinterVisualConfig): Int {
        val columnAdjust = when (column) {
            0 -> dot(DOUBLE_FIRST_COLUMN_EXTRA_X, config)
            1 -> dot(DOUBLE_SECOND_COLUMN_EXTRA_X, config)
            else -> 0
        }
        return column * config.labelWidthDots + columnAdjust
    }

    private fun doublePrintWidth(config: PrinterVisualConfig): Int =
        config.labelWidthDots * DOUBLE_LABEL_COLUMNS + dot(DOUBLE_COLUMNS_EXTRA_PRINT_WIDTH, config)

    private fun s(base: Int, config: PrinterVisualConfig): Int =
        (base * config.scale * config.dpi.dotsPerInch / DESIGN_DPI.toFloat()).roundToInt().coerceAtLeast(1)

    private fun w(base: Int, config: PrinterVisualConfig): Int = dot(base, config).coerceAtLeast(1)

    private fun zplHeader(
        config: PrinterVisualConfig,
        printWidth: Int = config.labelWidthDots,
        labelLength: Int = config.labelLengthDots
    ): String {
        return """
^XA
^MMT
^PW$printWidth
^LL$labelLength
^LS0
^CI28
${zplPrintControls(config.speed, config.darkness)}
^LH0,0
${printOrientationZpl()}
""".trimIndent()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun logConfig(type: String, config: PrinterVisualConfig) = Unit

    private fun dmBlock(
        epcHex: String,
        orientation: String,
        config: PrinterVisualConfig,
        small: Boolean = false,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ): String {
        if (epcHex.isBlank()) return ""
        val baseX = when {
            printLayout == PrintLayoutOption.PANAMA && small -> 480
            printLayout == PrintLayoutOption.PANAMA -> 555
            small -> 473
            else -> 550
        }
        val baseY = when {
            printLayout == PrintLayoutOption.PANAMA && small -> 100
            printLayout == PrintLayoutOption.PANAMA -> 124
            small -> 66
            else -> 98
        }
        val maxSize = if (small) 4 else 5
        val size = s(4, config).coerceIn(2, maxSize)
        return "^FO${x(baseX, config)},${y(baseY, config)}^BX$orientation,$size,$DM_QUALITY,0,0,1,_,1^FD$epcHex^FS\n"
    }

    private fun zplPrintControls(printSpeed: PrintSpeedOption, darkness: Int): String {
        val safeDarkness = darkness.coerceIn(0, 30)
        return "${printSpeed.zplCommand}\n^MD$safeDarkness"
    }

    private fun prepareLabel(
        item: PriceItem,
        serial: Long,
        companyPrefixDigits: Int,
        epcMode: EpcMode,
        writeStyle: RfidWriteStyle,
        rfidEnabled: Boolean,
        small: Boolean,
        rfidProgramPosition: String? = null,
        epcToWrite: String? = null
    ): PreparedLabel {
        require(!item.eanHadNonDigits || !item.ean.isNullOrBlank()) {
            "El EAN recibido no contiene digitos."
        }
        val orientation = ORI()
        val barcode = sapBarcodeValue(item)
        val dateToPrint = mmYyFromFechaNoSlash(item.fecha) ?: printMonthYearNowNoSlash()
        val productCode = trimTo(up(if (item.satnr.isNullOrBlank()) item.matnr else item.satnr), 24)
        val colorCode = trimTo(
            up(
                when {
                    !item.attribute2.isNullOrBlank() -> item.attribute2
                    !item.fsh_mg_at2.isNullOrBlank() -> item.fsh_mg_at2
                    else -> ""
                }
            ),
            12
        )
        val sizeTxt = trimTo(nz(item.item_size ?: item.size1), 10)
        val sizeLabel = if (sizeTxt.isNotBlank()) "SIZE: $sizeTxt" else ""
        val productColor = trimTo(
            buildString {
                append(productCode)
                if (colorCode.isNotBlank()) {
                    append(" ")
                    append(colorCode)
                }
            },
            26
        )
        val line3 = buildString {
            append(productCode)
            if (colorCode.isNotBlank()) {
                append(" ")
                append(colorCode)
            }
            if (sizeLabel.isNotBlank()) {
                append("      ")
                append(sizeLabel)
            }
        }

        val epcHex = if (rfidEnabled) buildEpcHex(epcMode, item, serial, RFID_COMPANY_PREFIX_LENGTH) else ""
        val shouldWriteRfid = rfidEnabled && !item.rfid
        val shouldPrintDm = (!item.rfid) && epcHex.isNotBlank()
        val sgtinFields = if (shouldWriteRfid) sgtin96FieldsFrom(item.ean, serial) else null
        // ASW-RFID: when the job hands an EPC (server serial or random), that exact EPC is written,
        // so the log and the server know the real tag. Otherwise the old fixed-prefix block is used.
        val writeBlock = if (shouldWriteRfid && !epcToWrite.isNullOrBlank()) {
            rfidWriteFromEpc(epcToWrite, rfidProgramPosition)
        } else {
            sgtinFields?.let { rfidWriteChileCompat(it, rfidProgramPosition) }.orEmpty()
        }
        val dataMatrixHex = if (shouldPrintDm) epcHex else ""


        return PreparedLabel(
            orientation = orientation,
            brand = trimTo(up(item.brand_descr), 22),
            barcode = barcode,
            eanHadNonDigits = item.eanHadNonDigits,
            dateToPrint = dateToPrint,
            price1 = price1Konwa(item),
            price2 = price2Waerk(item),
            descLine2 = trimTo(line2ProductOnly(item.arktx), 46),
            productColor = productColor,
            sizeLabel = sizeLabel,
            line3 = line3,
            colorText = trimTo(up(item.color_text), 24),
            rfidWriteBlock = writeBlock,
            dataMatrixHex = dataMatrixHex
        )
    }

    fun zplFor(
        item: PriceItem,
        serial: Long,
        companyPrefixDigits: Int,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        rfidEnabled: Boolean = true,
        printSpeed: PrintSpeedOption = PrintSpeedOption.DEFAULT,
        darkness: Int = 10,
        labelSize: LabelSizeOption = LabelSizeOption.ACTUAL_55X35,
        dpi: PrintDpiOption = PrintDpiOption.DEFAULT,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ): String {
        val baseConfig = if (rfidEnabled) {
            PrinterVisualConfig.rfidDefault()
        } else {
            PrinterVisualConfig.normalDefault()
        }
        val config = baseConfig.copy(
            labelSize = labelSize,
            dpi = dpi,
            speed = printSpeed,
            darkness = darkness.coerceIn(0, 30)
        )

        return if (rfidEnabled) {
            generarZplRfid(
                item = item,
                serial = serial,
                companyPrefixDigits = companyPrefixDigits,
                epcMode = epcMode,
                writeStyle = writeStyle,
                configRfid = config,
                printLayout = printLayout
            )
        } else {
            generarZplNormal(
                item = item,
                companyPrefixDigits = companyPrefixDigits,
                epcMode = epcMode,
                writeStyle = writeStyle,
                configNormal = config,
                printLayout = printLayout
            )
        }
    }

    fun generarZplNormal(
        item: PriceItem,
        companyPrefixDigits: Int,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        configNormal: PrinterVisualConfig,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ): String {
        logConfig("NORMAL", configNormal)
        val prepared = prepareLabel(
            item = item,
            serial = 0L,
            companyPrefixDigits = companyPrefixDigits,
            epcMode = epcMode,
            writeStyle = writeStyle,
            rfidEnabled = false,
            small = configNormal.labelSize == LabelSizeOption.PEQUENA_45X25
        )

        return when (configNormal.labelSize) {
            LabelSizeOption.ACTUAL_55X35,
            LabelSizeOption.AVERY_AD387_U9_WEL -> generarNormal55x35(prepared, configNormal, printLayout)
            LabelSizeOption.PEQUENA_45X25 -> generarNormal45x25(prepared, configNormal, printLayout)
        }
    }

    fun generarZplNormalDoble(
        item: PriceItem,
        quantity: Int,
        companyPrefixDigits: Int,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        configNormal: PrinterVisualConfig,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ): List<String> {
        logConfig("NORMAL DOBLE", configNormal)
        val prepared = prepareLabel(
            item = item,
            serial = 0L,
            companyPrefixDigits = companyPrefixDigits,
            epcMode = epcMode,
            writeStyle = writeStyle,
            rfidEnabled = false,
            small = configNormal.labelSize == LabelSizeOption.PEQUENA_45X25
        )
        val safeQuantity = quantity.coerceAtLeast(1)
        return buildNormalDoubleRows(
            labels = sequence {
                repeat(safeQuantity) { yield(prepared) }
            },
            config = configNormal,
            printLayout = printLayout
        )
    }

    fun generarZplNormalDobleLote(
        items: List<PriceItem>,
        companyPrefixDigits: Int,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        configNormal: PrinterVisualConfig,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ): List<String> {
        if (items.isEmpty()) return emptyList()
        logConfig("NORMAL DOBLE LOTE", configNormal)

        return buildNormalDoubleRows(
            labels = sequence {
                for (item in items) {
                    val prepared = prepareLabel(
                        item = item,
                        serial = 0L,
                        companyPrefixDigits = companyPrefixDigits,
                        epcMode = epcMode,
                        writeStyle = writeStyle,
                        rfidEnabled = false,
                        small = configNormal.labelSize == LabelSizeOption.PEQUENA_45X25
                    )
                    repeat(item.qty.coerceAtLeast(1)) { yield(prepared) }
                }
            },
            config = configNormal,
            printLayout = printLayout
        )
    }

    private fun buildNormalDoubleRows(
        labels: Sequence<PreparedLabel>,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): List<String> {
        val rows = mutableListOf<String>()
        var pendingLeft: PreparedLabel? = null

        for (label in labels) {
            val left = pendingLeft
            if (left == null) {
                pendingLeft = label
            } else {
                rows += buildNormalDoubleRow(left, label, config, printLayout)
                pendingLeft = null
            }
        }

        pendingLeft?.let { rows += buildNormalDoubleRow(it, null, config, printLayout) }
        return rows
    }

    private fun buildNormalDoubleRow(
        left: PreparedLabel,
        right: PreparedLabel?,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = when (config.labelSize) {
        LabelSizeOption.ACTUAL_55X35,
        LabelSizeOption.AVERY_AD387_U9_WEL -> buildNormalDoubleRow55x35(left, right, config, printLayout)
        LabelSizeOption.PEQUENA_45X25 -> buildNormalDoubleRow45x25(left, right, config, printLayout)
    }

    fun generarZplRfid(
        item: PriceItem,
        serial: Long,
        companyPrefixDigits: Int,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        configRfid: PrinterVisualConfig,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE,
        epcHex: String? = null
    ): String {
        logConfig("RFID", configRfid)
        val prepared = prepareLabel(
            item = item,
            serial = serial,
            companyPrefixDigits = companyPrefixDigits,
            epcMode = epcMode,
            writeStyle = writeStyle,
            rfidEnabled = true,
            small = configRfid.labelSize == LabelSizeOption.PEQUENA_45X25,
            rfidProgramPosition = if (
                configRfid.labelSize == LabelSizeOption.AVERY_AD387_U9_WEL
            ) {
                configRfid.rfidProgramPosition
            } else {
                null
            },
            epcToWrite = epcHex
        )

        return when (configRfid.labelSize) {
            LabelSizeOption.ACTUAL_55X35,
            LabelSizeOption.AVERY_AD387_U9_WEL -> generarRfid55x35(prepared, configRfid, printLayout)
            LabelSizeOption.PEQUENA_45X25 -> generarRfid45x25(prepared, configRfid, printLayout)
        }
    }

    private fun generarNormal55x35(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = if (printLayout == PrintLayoutOption.PANAMA) {
        buildPanama55x35(p, config)
    } else {
        build55x35(p, config, rfidVisual = false)
    }

    private fun generarNormal45x25(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = if (printLayout == PrintLayoutOption.PANAMA) {
        buildPanama45x25(p, config)
    } else {
        build45x25(p, config, rfidVisual = false)
    }

    private fun generarRfid55x35(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = if (printLayout == PrintLayoutOption.PANAMA) {
        buildPanama55x35(p, config)
    } else {
        build55x35(p, config, rfidVisual = true)
    }

    private fun generarRfid45x25(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = if (printLayout == PrintLayoutOption.PANAMA) {
        buildPanama45x25(p, config)
    } else {
        build45x25(p, config, rfidVisual = true)
    }

    private fun buildPanama55x35(p: PreparedLabel, config: PrinterVisualConfig): String = buildString {
        append(zplHeader(config))
        append('\n')

        if (p.rfidWriteBlock.isNotBlank()) {
            append(p.rfidWriteBlock)
            append('\n')
        }
        if (p.dataMatrixHex.isNotBlank()) {
            append(
                dmBlock(
                    epcHex = p.dataMatrixHex,
                    orientation = p.orientation,
                    config = config,
                    printLayout = PrintLayoutOption.PANAMA
                )
            )
            append('\n')
        }

        appendPanama55x35Cell(p, config, originX = 0, originY = 0)
        append("\n^PQ1,0,1,Y\n^XZ")
    }

    private fun buildPanama45x25(p: PreparedLabel, config: PrinterVisualConfig): String = buildString {
        append(zplHeader(config))
        append('\n')

        if (p.rfidWriteBlock.isNotBlank()) {
            append(p.rfidWriteBlock)
            append('\n')
        }
        if (p.dataMatrixHex.isNotBlank()) {
            append(
                dmBlock(
                    epcHex = p.dataMatrixHex,
                    orientation = p.orientation,
                    config = config,
                    small = true,
                    printLayout = PrintLayoutOption.PANAMA
                )
            )
            append('\n')
        }

        appendPanama45x25Cell(p, config, originX = 0, originY = 0)
        append("\n^PQ1,0,1,Y\n^XZ")
    }

    /**
     * Panamá retains the existing barcode/EPC data, but distributes the visual
     * fields like the reference label: two prices on the right, color on its
     * own line, and the DataMatrix above the barcode area.
     */
    private fun StringBuilder.appendPanama55x35Cell(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        originX: Int,
        originY: Int
    ) {
        val primaryPrice = p.price1.ifBlank { p.price2 }
        val secondaryPrice = if (p.price1.isNotBlank()) p.price2 else ""
        val color = p.colorText.ifBlank { p.productColor }

        val leftX = 82
        val priceX = 445
        val priceBoxW = 170
        val brandY = 35
        val price1Y = 31
        val price2Y = 76
        val descY = 82
        val productX = 82
        val productY = 114
        val sizeX = 315
        val colorY = 148
        val dateX = 552
        val dateY = 196
        val barX = 112
        val barY = 238
        val barH = 112
        val barBy = 5
        val barcodeTextW = 510

        fun appendPrice(value: String, priceY: Int) {
            val parts = splitPanamaPrice(value)
            if (parts.currencyCode != null) {
                /*
                 * Base composition requested for Panama:
                 *   ^FO400 ... DOP   ^FO445 ... 4495
                 * Both use height 42. For a long amount we widen its field
                 * towards the left and move the currency farther left, so the
                 * two fields never meet while keeping the same visual height.
                 */
                val amount = trimTo(parts.amount, 18)
                val extraCharacters = (amount.length - 7).coerceAtLeast(0)
                val longAmountExpansion = extraCharacters * 20
                val currencyX = 400 - (extraCharacters * 36)
                val amountX = priceX - longAmountExpansion
                val amountBoxWidth = priceBoxW + longAmountExpansion

                append("^FO${originX + x(currencyX, config)},${originY + y(priceY, config)}^A0${p.orientation},${s(42, config)},${s(42, config)}^FB${w(75, config)},1,0,R^FH\\^FD${parts.currencyCode}^FS\n")
                append("^FO${originX + x(amountX, config)},${originY + y(priceY, config)}^A0${p.orientation},${s(42, config)},${s(42, config)}^FB${w(amountBoxWidth, config)},1,0,R^FH\\^FD$amount^FS\n")
                return
            }
            append("^FO${originX + x(priceX, config)},${originY + y(priceY, config)}^A0${p.orientation},${s(42, config)},${s(42, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${trimTo(parts.amount, 14)}^FS\n")
        }

        append("^FO${originX + x(leftX, config)},${originY + y(brandY, config)}^A0${p.orientation},${s(30, config)},${s(26, config)}^FB${w(270, config)},1,0,L^FH\\^FD${trimTo(p.brand, 22)}^FS\n")
        if (primaryPrice.isNotBlank()) {
            appendPrice(primaryPrice, price1Y)
        }
        if (secondaryPrice.isNotBlank()) {
            appendPrice(secondaryPrice, price2Y)
        }

        append("^FO${originX + x(leftX, config)},${originY + y(descY, config)}^A0${p.orientation},${s(24, config)},${s(21, config)}^FB${w(350, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 37)}^FS\n")
        append("^FO${originX + x(productX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(27, config)},${s(24, config)}^FB${w(260, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 25)}^FS\n")
        if (p.sizeLabel.isNotBlank()) {
            append("^FO${originX + x(sizeX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(27, config)},${s(24, config)}^FB${w(140, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 14)}^FS\n")
        }
        if (color.isNotBlank()) {
            append("^FO${originX + x(leftX, config)},${originY + y(colorY, config)}^A0${p.orientation},${s(25, config)},${s(22, config)}^FB${w(400, config)},1,0,L^FH\\^FD${trimTo(color, 32)}^FS\n")
        }

        appendEanCorrectionMark(p, config, dateX, dateY, originX, originY)
        append("^FO${originX + x(dateX, config)},${originY + y(dateY, config)}^A0${p.orientation},${s(15, config)},${s(14, config)}^FD${p.dateToPrint}^FS\n")
        append(
            """
^BY${s(barBy, config).coerceIn(2, 5)},2,${s(barH, config)}
^FO${originX + x(barX, config)},${originY + y(barY, config)}^BC${p.orientation},${s(barH, config)},N,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
        )
        append("^FO${originX + x(barX, config)},${originY + y(barY + barH + 3, config)}^A0${p.orientation},${s(42, config)},${s(42, config)}^FB${w(barcodeTextW, config)},1,0,C^FH\\^FD${p.barcode}^FS\n")
        append('\n')
    }

    private fun StringBuilder.appendPanama45x25Cell(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        originX: Int,
        originY: Int
    ) {
        val primaryPrice = p.price1.ifBlank { p.price2 }
        val secondaryPrice = if (p.price1.isNotBlank()) p.price2 else ""
        val color = p.colorText.ifBlank { p.productColor }

        val leftX = 62
        val priceX = 335
        val priceBoxW = 150
        val brandY = 24
        val price1Y = 21
        val price2Y = 57
        val descY = 62
        val productX = 62
        val productY = 89
        val sizeX = 245
        val colorY = 114
        val dateX = 455
        val dateY = 178
        val barX = 89
        val barY = 194
        val barH = 72
        val barBy = 4
        val barcodeTextW = 430

        append("^FO${originX + x(leftX, config)},${originY + y(brandY, config)}^A0${p.orientation},${s(26, config)},${s(23, config)}^FB${w(220, config)},1,0,L^FH\\^FD${trimTo(p.brand, 20)}^FS\n")
        if (primaryPrice.isNotBlank()) {
            append("^FO${originX + x(priceX, config)},${originY + y(price1Y, config)}^A0${p.orientation},${s(36, config)},${s(36, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${trimTo(primaryPrice, 16)}^FS\n")
        }
        if (secondaryPrice.isNotBlank()) {
            append("^FO${originX + x(priceX, config)},${originY + y(price2Y, config)}^A0${p.orientation},${s(23, config)},${s(23, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${trimTo(secondaryPrice, 18)}^FS\n")
        }

        append("^FO${originX + x(leftX, config)},${originY + y(descY, config)}^A0${p.orientation},${s(20, config)},${s(18, config)}^FB${w(260, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 29)}^FS\n")
        append("^FO${originX + x(productX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(23, config)},${s(20, config)}^FB${w(205, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 20)}^FS\n")
        if (p.sizeLabel.isNotBlank()) {
            append("^FO${originX + x(sizeX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(23, config)},${s(20, config)}^FB${w(130, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 12)}^FS\n")
        }
        if (color.isNotBlank()) {
            append("^FO${originX + x(leftX, config)},${originY + y(colorY, config)}^A0${p.orientation},${s(21, config)},${s(19, config)}^FB${w(350, config)},1,0,L^FH\\^FD${trimTo(color, 28)}^FS\n")
        }

        appendEanCorrectionMark(p, config, dateX, dateY, originX, originY)
        append("^FO${originX + x(dateX, config)},${originY + y(dateY, config)}^A0${p.orientation},${s(12, config)},${s(12, config)}^FD${p.dateToPrint}^FS\n")
        append(
            """
^BY${s(barBy, config).coerceIn(2, 4)},2,${s(barH, config)}
^FO${originX + x(barX, config)},${originY + y(barY, config)}^BC${p.orientation},${s(barH, config)},N,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
        )
        append("^FO${originX + x(barX, config)},${originY + y(barY + barH + 2, config)}^A0${p.orientation},${s(14, config)},${s(14, config)}^FB${w(barcodeTextW, config)},1,0,C^FH\\^FD${p.barcode}^FS\n")
        append('\n')
    }

    private fun build55x35(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        rfidVisual: Boolean
    ): String {
        val leftX = 92
        val priceX = 490
        val priceBoxW = 160
        val brandY = 38
        val priceY = 35
        val descY = 92
        val productY = 126
        val sizeY = 162
        val dateX = if (rfidVisual) 550 else 619
        val dateY = 176
        val barX = 92
        val barY = 222
        val barH = 135
        val barBy = 4
        val barRatio = 2
        val descW = 440

        return buildString {
            append(zplHeader(config))
            append('\n')

            if (p.rfidWriteBlock.isNotBlank()) {
                append(p.rfidWriteBlock)
                append('\n')
            }
            if (p.dataMatrixHex.isNotBlank()) {
                append(dmBlock(p.dataMatrixHex, p.orientation, config, small = false))
                append('\n')
            }

            appendEanCorrectionMark(p, config, dateX, dateY)
            append("^FO${x(dateX, config)},${y(dateY, config)}^A0${p.orientation},${s(17, config)},${s(15, config)}^FD${p.dateToPrint}^FS\n")
            append(
                """
^BY${s(barBy, config).coerceIn(2, 5)},$barRatio,${s(barH, config)}
^FO${x(barX, config)},${y(barY, config)}^BC${p.orientation},${s(barH, config)},Y,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
            )
            append('\n')

            append("^FO${x(leftX, config)},${y(brandY, config)}^A0${p.orientation},${s(33, config)},${s(28, config)}^FB${w(250, config)},1,0,L^FH\\^FD${p.brand}^FS\n")
            append("^FO${x(priceX, config)},${y(priceY, config)}^A0${p.orientation},${s(46, config)},${s(46, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${p.price1}^FS\n")

            append("^FO${x(leftX, config)},${y(descY, config)}^A0${p.orientation},${s(28, config)},${s(24, config)}^FB${w(descW, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 38)}^FS\n")
            append("^FO${x(leftX, config)},${y(productY, config)}^A0${p.orientation},${s(31, config)},${s(25, config)}^FB${w(485, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 38)}^FS\n")
            if (p.sizeLabel.isNotBlank()) {
                append("^FO${x(leftX, config)},${y(sizeY, config)}^A0${p.orientation},${s(31, config)},${s(25, config)}^FB${w(250, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 16)}^FS\n")
            }

            append("\n^PQ1,0,1,Y\n^XZ")
        }
    }

    private fun build45x25(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        rfidVisual: Boolean
    ): String {
        val leftX = 78
        val priceX = 396
        val priceBoxW = 142
        val brandY = 24
        val priceY = 24
        val descY = 70
        val productY = 99
        val sizeY = 124
        val dateX = 499
        val dateY = 145
        val barX = 78
        val barY = 154
        val barH = 103
        val barBy = 3
        val barRatio = 2
        val descW = 370

        return buildString {
            append(zplHeader(config))
            append('\n')

            if (p.rfidWriteBlock.isNotBlank()) {
                append(p.rfidWriteBlock)
                append('\n')
            }
            if (p.dataMatrixHex.isNotBlank()) {
                append(dmBlock(p.dataMatrixHex, p.orientation, config, small = true))
                append('\n')
            }

            appendEanCorrectionMark(p, config, dateX, dateY)
            append("^FO${x(dateX, config)},${y(dateY, config)}^A0${p.orientation},${s(14, config)},${s(13, config)}^FD${p.dateToPrint}^FS\n")
            append(
                """
^BY${s(barBy, config).coerceIn(2, 4)},$barRatio,${s(barH, config)}
^FO${x(barX, config)},${y(barY, config)}^BC${p.orientation},${s(barH, config)},Y,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
            )
            append('\n')

            append("^FO${x(leftX, config)},${y(brandY, config)}^A0${p.orientation},${s(28, config)},${s(24, config)}^FB${w(220, config)},1,0,L^FH\\^FD${trimTo(p.brand, 20)}^FS\n")
            append("^FO${x(priceX, config)},${y(priceY, config)}^A0${p.orientation},${s(37, config)},${s(37, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${trimTo(p.price1, 18)}^FS\n")

            append("^FO${x(leftX, config)},${y(descY, config)}^A0${p.orientation},${s(23, config)},${s(21, config)}^FB${w(descW, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 32)}^FS\n")
            append("^FO${x(leftX, config)},${y(productY, config)}^A0${p.orientation},${s(26, config)},${s(23, config)}^FB${w(390, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 30)}^FS\n")
            if (p.sizeLabel.isNotBlank()) {
                append("^FO${x(leftX, config)},${y(sizeY, config)}^A0${p.orientation},${s(26, config)},${s(23, config)}^FB${w(220, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 16)}^FS\n")
            }

            append("\n^PQ1,0,1,Y\n^XZ")
        }
    }

    private fun buildNormalDoubleRow55x35(
        left: PreparedLabel,
        right: PreparedLabel?,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = buildString {
        append(
            zplHeader(
                config = config,
                printWidth = doublePrintWidth(config),
                labelLength = config.labelLengthDots
            )
        )
        append('\n')

        appendNormal55x35Cell(
            p = left,
            config = config,
            originX = doubleColumnOriginX(0, config),
            originY = 0,
            printLayout = printLayout
        )
        append('\n')

        if (right != null) {
            appendNormal55x35Cell(
                p = right,
                config = config,
                originX = doubleColumnOriginX(1, config),
                originY = 0,
                printLayout = printLayout
            )
            append('\n')
        }

        append("\n^PQ1,0,1,Y\n^XZ")
    }

    private fun buildNormalDoubleRow45x25(
        left: PreparedLabel,
        right: PreparedLabel?,
        config: PrinterVisualConfig,
        printLayout: PrintLayoutOption
    ): String = buildString {
        append(
            zplHeader(
                config = config,
                printWidth = doublePrintWidth(config),
                labelLength = config.labelLengthDots
            )
        )
        append('\n')

        appendNormal45x25Cell(
            p = left,
            config = config,
            originX = doubleColumnOriginX(0, config),
            originY = 0,
            printLayout = printLayout
        )
        append('\n')

        if (right != null) {
            appendNormal45x25Cell(
                p = right,
                config = config,
                originX = doubleColumnOriginX(1, config),
                originY = 0,
                printLayout = printLayout
            )
            append('\n')
        }

        append("\n^PQ1,0,1,Y\n^XZ")
    }

    private fun buildNormalDouble55x35(
        p: PreparedLabel,
        labelsInPage: Int,
        config: PrinterVisualConfig
    ): String {
        val safeCount = labelsInPage.coerceIn(1, DOUBLE_LABEL_CAPACITY)

        return buildString {
            append(
                zplHeader(
                    config = config,
                    printWidth = doublePrintWidth(config),
                    labelLength = config.labelLengthDots * DOUBLE_LABEL_ROWS
                )
            )
            append('\n')

            repeat(safeCount) { index ->
                val column = index % DOUBLE_LABEL_COLUMNS
                val row = index / DOUBLE_LABEL_COLUMNS
                appendNormal55x35Cell(
                    p = p,
                    config = config,
                    originX = doubleColumnOriginX(column, config),
                    originY = row * config.labelLengthDots
                )
                append('\n')
            }

            append("\n^PQ1,0,1,Y\n^XZ")
        }
    }

    private fun StringBuilder.appendNormal55x35Cell(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        originX: Int,
        originY: Int,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ) {
        if (printLayout == PrintLayoutOption.PANAMA) {
            appendPanama55x35Cell(p, config, originX, originY)
            return
        }

        val leftX = 92
        val priceX = 490
        val priceBoxW = 160
        val brandY = 38
        val priceY = 35
        val descY = 92
        val productY = 126
        val sizeY = 162
        val dateX = 619
        val dateY = 176
        val barX = 92
        val barY = 222
        val barH = 135
        val barBy = 4
        val barRatio = 2
        val descW = 440

        appendEanCorrectionMark(p, config, dateX, dateY, originX, originY)
        append("^FO${originX + x(dateX, config)},${originY + y(dateY, config)}^A0${p.orientation},${s(17, config)},${s(15, config)}^FD${p.dateToPrint}^FS\n")
        append(
            """
^BY${s(barBy, config).coerceIn(2, 5)},$barRatio,${s(barH, config)}
^FO${originX + x(barX, config)},${originY + y(barY, config)}^BC${p.orientation},${s(barH, config)},Y,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
        )
        append('\n')

        append("^FO${originX + x(leftX, config)},${originY + y(brandY, config)}^A0${p.orientation},${s(33, config)},${s(28, config)}^FB${w(250, config)},1,0,L^FH\\^FD${p.brand}^FS\n")
        append("^FO${originX + x(priceX, config)},${originY + y(priceY, config)}^A0${p.orientation},${s(46, config)},${s(46, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${p.price1}^FS\n")

        append("^FO${originX + x(leftX, config)},${originY + y(descY, config)}^A0${p.orientation},${s(28, config)},${s(24, config)}^FB${w(descW, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 38)}^FS\n")
        append("^FO${originX + x(leftX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(31, config)},${s(25, config)}^FB${w(485, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 38)}^FS\n")
        if (p.sizeLabel.isNotBlank()) {
            append("^FO${originX + x(leftX, config)},${originY + y(sizeY, config)}^A0${p.orientation},${s(31, config)},${s(25, config)}^FB${w(250, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 16)}^FS\n")
        }
    }

    private fun buildNormalDouble45x25(
        p: PreparedLabel,
        labelsInPage: Int,
        config: PrinterVisualConfig
    ): String {
        val safeCount = labelsInPage.coerceIn(1, DOUBLE_LABEL_CAPACITY)

        return buildString {
            append(
                zplHeader(
                    config = config,
                    printWidth = doublePrintWidth(config),
                    labelLength = config.labelLengthDots * DOUBLE_LABEL_ROWS
                )
            )
            append('\n')

            repeat(safeCount) { index ->
                val column = index % DOUBLE_LABEL_COLUMNS
                val row = index / DOUBLE_LABEL_COLUMNS
                appendNormal45x25Cell(
                    p = p,
                    config = config,
                    originX = doubleColumnOriginX(column, config),
                    originY = row * config.labelLengthDots
                )
                append('\n')
            }

            append("\n^PQ1,0,1,Y\n^XZ")
        }
    }

    private fun StringBuilder.appendNormal45x25Cell(
        p: PreparedLabel,
        config: PrinterVisualConfig,
        originX: Int,
        originY: Int,
        printLayout: PrintLayoutOption = PrintLayoutOption.CHILE
    ) {
        if (printLayout == PrintLayoutOption.PANAMA) {
            appendPanama45x25Cell(p, config, originX, originY)
            return
        }

        val leftX = 78
        val priceX = 396
        val priceBoxW = 142
        val brandY = 24
        val priceY = 24
        val descY = 70
        val productY = 99
        val sizeY = 124
        val dateX = 499
        val dateY = 145
        val barX = 78
        val barY = 154
        val barH = 103
        val barBy = 3
        val barRatio = 2
        val descW = 370

        appendEanCorrectionMark(p, config, dateX, dateY, originX, originY)
        append("^FO${originX + x(dateX, config)},${originY + y(dateY, config)}^A0${p.orientation},${s(14, config)},${s(13, config)}^FD${p.dateToPrint}^FS\n")
        append(
            """
^BY${s(barBy, config).coerceIn(2, 4)},$barRatio,${s(barH, config)}
^FO${originX + x(barX, config)},${originY + y(barY, config)}^BC${p.orientation},${s(barH, config)},Y,N,N,A
^FD${p.barcode}^FS
""".trimIndent()
        )
        append('\n')

        append("^FO${originX + x(leftX, config)},${originY + y(brandY, config)}^A0${p.orientation},${s(28, config)},${s(24, config)}^FB${w(220, config)},1,0,L^FH\\^FD${trimTo(p.brand, 20)}^FS\n")
        append("^FO${originX + x(priceX, config)},${originY + y(priceY, config)}^A0${p.orientation},${s(37, config)},${s(37, config)}^FB${w(priceBoxW, config)},1,0,R^FH\\^FD${trimTo(p.price1, 18)}^FS\n")

        append("^FO${originX + x(leftX, config)},${originY + y(descY, config)}^A0${p.orientation},${s(23, config)},${s(21, config)}^FB${w(descW, config)},1,0,L^FH\\^FD${trimTo(p.descLine2, 32)}^FS\n")
        append("^FO${originX + x(leftX, config)},${originY + y(productY, config)}^A0${p.orientation},${s(26, config)},${s(23, config)}^FB${w(390, config)},1,0,L^FH\\^FD${trimTo(p.productColor, 30)}^FS\n")
        if (p.sizeLabel.isNotBlank()) {
            append("^FO${originX + x(leftX, config)},${originY + y(sizeY, config)}^A0${p.orientation},${s(26, config)},${s(23, config)}^FB${w(220, config)},1,0,L^FH\\^FD${trimTo(p.sizeLabel, 16)}^FS\n")
        }
    }

    fun zplForTwoColumns(
        left: PriceItem,
        right: PriceItem,
        serialLeft: Long,
        companyPrefixDigits: Int,
        priceStyle: CurrencyStyle = CurrencyStyle.AUTO,
        epcMode: EpcMode = EpcMode.ASCII_EAN12,
        writeStyle: RfidWriteStyle = RfidWriteStyle.WebCompat,
        printSpeed: PrintSpeedOption = PrintSpeedOption.DEFAULT,
        darkness: Int = 10,
        labelSize: LabelSizeOption = LabelSizeOption.ACTUAL_55X35,
        dpi: PrintDpiOption = PrintDpiOption.DEFAULT
    ): String {
        return zplFor(
            item = left,
            serial = serialLeft,
            companyPrefixDigits = companyPrefixDigits,
            epcMode = epcMode,
            writeStyle = writeStyle,
            rfidEnabled = false,
            printSpeed = printSpeed,
            darkness = darkness,
            labelSize = labelSize,
            dpi = dpi
        )
    }
}
