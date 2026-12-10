package com.aswgroup.rfidinventory.print

import kotlin.math.roundToInt

const val PRINT_OFFSET_MIN = -100
const val PRINT_OFFSET_MAX = 100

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
            values().firstOrNull { it.dotsPerInch == dpi } ?: DEFAULT
    }
}

enum class LabelSizeOption(
    val label: String,
    val widthCm: Double,
    val heightCm: Double,
    val pw300dpi: Int,
    val ll300dpi: Int,
    /**
     * Distance from the start of one label to the start of the next label on
     * the roll.  It can be larger than the die-cut height when the gap is
     * large, as it is for the Avery AD-387 U9 WEL material.
     */
    val mediaPitchCm: Double = heightCm
) {
    ACTUAL_55X35("5.5 cm x 3.5 cm", 5.5, 3.5, 650, 413),
    PEQUENA_45X25("4.5 cm x 2.5 cm", 4.5, 2.5, 531, 295),
    AVERY_AD387_U9_WEL(
        "Avery AD-387 U9 WEL (5.4 cm x 3.4 cm; paso 5.08 cm)",
        5.4,
        3.4,
        638,
        600,
        5.08
    );

    fun printWidth(dpi: PrintDpiOption): Int =
        (widthCm / 2.54 * dpi.dotsPerInch).roundToInt()

    fun mediaPitchDots(dpi: PrintDpiOption): Int =
        (mediaPitchCm / 2.54 * dpi.dotsPerInch).roundToInt()

    companion object {
        fun fromName(name: String?): LabelSizeOption =
            values().firstOrNull { it.name == name } ?: ACTUAL_55X35
    }
}

enum class NormalLabelLayoutOption(val label: String) {
    SIMPLE("Simple"),
    DOUBLE("Doble");

    companion object {
        fun fromName(name: String?): NormalLabelLayoutOption =
            values().firstOrNull { it.name == name } ?: SIMPLE
    }
}

/**
 * Defines only the visual distribution of the printed label.  It deliberately
 * does not change the RFID/EPC commands or the printer configuration.
 */
enum class PrintLayoutOption(val label: String) {
    CHILE("Impresion Chile"),
    PANAMA("Impresion Panama");

    companion object {
        fun fromName(name: String?): PrintLayoutOption =
            values().firstOrNull { it.name == name } ?: CHILE
    }
}

/**
 * Presets for the RFID programming position of the Avery AD-387 U9 WEL.
 * Operators choose a descriptive option; only the ZPL generator sees the
 * Zebra F/B command. The automatic option intentionally sends no ^RS
 * position so the value calculated by the printer's RFID calibration is kept.
 */
enum class AveryRfidProgramPositionOption(
    val zplPosition: String?,
    val label: String,
    val description: String
) {
    AUTOMATIC(
        zplPosition = null,
        label = "Automatica (usar calibracion RFID)",
        description = "Recomendada para las etiquetas Avery."
    ),
    BACK_1(
        zplPosition = "B1",
        label = "Ajuste hacia atras: 1 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    ),
    BACK_2(
        zplPosition = "B2",
        label = "Ajuste hacia atras: 2 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    ),
    BACK_5(
        zplPosition = "B5",
        label = "Ajuste hacia atras: 5 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    ),
    FORWARD_1(
        zplPosition = "F1",
        label = "Ajuste hacia adelante: 1 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    ),
    FORWARD_2(
        zplPosition = "F2",
        label = "Ajuste hacia adelante: 2 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    ),
    FORWARD_5(
        zplPosition = "F5",
        label = "Ajuste hacia adelante: 5 mm",
        description = "Solo si fue indicado durante una prueba tecnica."
    );

    companion object {
        fun fromZplPosition(value: String?): AveryRfidProgramPositionOption =
            entries.firstOrNull { it.zplPosition == value } ?: AUTOMATIC
    }
}

data class PrinterVisualConfig(
    val ip: String,
    val labelSize: LabelSizeOption,
    val dpi: PrintDpiOption,
    val speed: PrintSpeedOption,
    val darkness: Int,
    val offsetX: Int,
    val offsetY: Int,
    val scale: Float,
    /**
     * RFID programming position used only by the Avery AD-387 U9 WEL profile.
     * Null uses the position established by the printer's RFID calibration.
     */
    val rfidProgramPosition: String? = null
) {
    val labelWidthDots: Int
        get() = labelSize.printWidth(dpi)

    val labelLengthDots: Int
        get() = labelSize.mediaPitchDots(dpi)

    companion object {
        fun normalDefault(ip: String = "") = PrinterVisualConfig(
            ip = ip,
            labelSize = LabelSizeOption.ACTUAL_55X35,
            dpi = PrintDpiOption.DEFAULT,
            speed = PrintSpeedOption.DEFAULT,
            darkness = 10,
            offsetX = -40,
            offsetY = 0,
            scale = 1.00f,
            rfidProgramPosition = null
        )

        fun rfidDefault(ip: String = "") = PrinterVisualConfig(
            ip = ip,
            labelSize = LabelSizeOption.ACTUAL_55X35,
            dpi = PrintDpiOption.DEFAULT,
            speed = PrintSpeedOption.DEFAULT,
            darkness = 10,
            offsetX = -40,
            offsetY = 0,
            scale = 1.00f,
            rfidProgramPosition = null
        )
    }
}
