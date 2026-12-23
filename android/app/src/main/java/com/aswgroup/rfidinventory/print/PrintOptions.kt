package com.aswgroup.rfidinventory.print

import kotlin.math.roundToInt

data class PrintSpeedOption(
    val label: String,
    val mmPerSecond: Int,
    val ips: Int
) {
    val zplCommand: String
        get() = "^PR$ips,$ips,$ips"

    companion object {
        val DEFAULT = PrintSpeedOption("51 MM/S", 51, 2)

        val options = listOf(
            PrintSpeedOption("25 MM/S", 25, 1),
            PrintSpeedOption("51 MM/S", 51, 2),
            PrintSpeedOption("76 MM/S", 76, 3),
            PrintSpeedOption("102 MM/S", 102, 4),
            PrintSpeedOption("127 MM/S", 127, 5),
            PrintSpeedOption("152 MM/S", 152, 6),
            PrintSpeedOption("178 MM/S", 178, 7),
            PrintSpeedOption("203 MM/S", 203, 8),
            PrintSpeedOption("229 MM/S", 229, 9),
            PrintSpeedOption("254 MM/S", 254, 10)
        )

        fun fromIps(ips: Int): PrintSpeedOption =
            options.firstOrNull { it.ips == ips } ?: DEFAULT
    }
}

enum class PrintDpiOption(val label: String, val dotsPerInch: Int) {
    DPI_203("203 DPI", 203),
    DPI_300("300 DPI", 300);

    companion object {
        val DEFAULT = DPI_300

        fun fromDpi(dpi: Int?): PrintDpiOption =
            entries.firstOrNull { it.dotsPerInch == dpi } ?: DEFAULT
    }
}

/**
 * Label models, chosen per printer in Configuración (drop-down). Today one per printer type; new models are added
 * here (with their design in ZplGenerator) when they exist.
 */
enum class LabelSizeOption(val label: String, val widthCm: Double, val heightCm: Double, val rfid: Boolean) {
    RFID_54X33("5.4 × 3.3 cm", 5.4, 3.3, true),
    NORMAL_57X32("5.7 × 3.2 cm", 5.7, 3.2, false);

    companion object {
        fun forPrinter(rfid: Boolean) = entries.filter { it.rfid == rfid }
        fun default(rfid: Boolean) = forPrinter(rfid).first()
        fun fromName(name: String?, rfid: Boolean) = forPrinter(rfid).firstOrNull { it.name == name } ?: default(rfid)
    }
}

/**
 * One printer (RFID or normal). Position corrections are not here on purpose: if a printer prints shifted,
 * it is adjusted in the printer itself (Left Position / Label Top).
 */
data class PrinterVisualConfig(
    val ip: String,
    val dpi: PrintDpiOption,
    val speed: PrintSpeedOption,
    val darkness: Int,
    /** true = RFID printer, false = normal printer. */
    val rfid: Boolean = false,
    /** Label model loaded in this printer. */
    val labelSize: LabelSizeOption = LabelSizeOption.default(rfid),
) {
    val widthCm: Double get() = labelSize.widthCm
    val heightCm: Double get() = labelSize.heightCm
    val labelWidthDots: Int get() = (widthCm / 2.54 * dpi.dotsPerInch).roundToInt()
    val labelLengthDots: Int get() = (heightCm / 2.54 * dpi.dotsPerInch).roundToInt()

    companion object {
        fun normalDefault(ip: String = "") = PrinterVisualConfig(ip, PrintDpiOption.DEFAULT, PrintSpeedOption.DEFAULT, 10, rfid = false)
        fun rfidDefault(ip: String = "") = PrinterVisualConfig(ip, PrintDpiOption.DEFAULT, PrintSpeedOption.DEFAULT, 10, rfid = true)
    }
}
