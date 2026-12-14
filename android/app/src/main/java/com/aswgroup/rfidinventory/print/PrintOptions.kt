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

/** The only label: 5.5 cm × 3.5 cm. */
const val LABEL_WIDTH_CM = 5.5
const val LABEL_HEIGHT_CM = 3.5

/**
 * One printer (RFID or normal). Position corrections are not here on purpose: if a printer prints shifted,
 * it is adjusted in the printer itself (Left Position / Label Top).
 */
data class PrinterVisualConfig(
    val ip: String,
    val dpi: PrintDpiOption,
    val speed: PrintSpeedOption,
    val darkness: Int,
) {
    val labelWidthDots: Int get() = (LABEL_WIDTH_CM / 2.54 * dpi.dotsPerInch).roundToInt()
    val labelLengthDots: Int get() = (LABEL_HEIGHT_CM / 2.54 * dpi.dotsPerInch).roundToInt()

    companion object {
        fun normalDefault(ip: String = "") = PrinterVisualConfig(ip, PrintDpiOption.DEFAULT, PrintSpeedOption.DEFAULT, 10)
        fun rfidDefault(ip: String = "") = PrinterVisualConfig(ip, PrintDpiOption.DEFAULT, PrintSpeedOption.DEFAULT, 10)
    }
}
