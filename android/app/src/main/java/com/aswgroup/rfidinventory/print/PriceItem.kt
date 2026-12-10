package com.aswgroup.rfidinventory.print

/**
 * One article of an LPN as SAP CPI returns it (one <PRICE> element). Field names are kept from the old
 * RFIDPrinterApp so the label layouts (ZplGenerator) stay identical.
 */
data class PriceItem(
    val vbeln: String? = null,
    val matnr: String? = null,
    val land1: String? = null,
    val spras: String? = null,
    val arktx: String? = null,          // description
    val lfimg: String? = null,          // raw delivered quantity
    val waerk: String? = null,          // currency for price 2
    val fsh_mg_at2: String? = null,
    val size1: String? = null,
    val satnr: String? = null,
    val attribute2: String? = null,
    val brand_descr: String? = null,    // brand
    val konwa: String? = null,          // symbol for price 1, e.g. $
    val kbetr2: String? = null,         // price 1
    val kbetr: String? = null,          // price 2
    val ean: String? = null,            // digits only
    val qty: Int = 0,                   // labels to print
    /** SAP <RFID> flag: X/Y/1/TRUE = the article already has a factory RFID tag → normal price label. */
    val rfid: Boolean = false,
    val erdat: String? = null,
    val item_size: String? = null,
    val color_text: String? = null,
    val fecha: String? = null,          // e.g. 2026-02-27T... → MMYY on the label
    val eanHadNonDigits: Boolean = false,
) {
    /** Empty RFID flag: the article has no tag, so it goes to the RFID printer and gets one encoded. */
    val needsRfidLabel: Boolean get() = !rfid

    val size: String get() = (item_size ?: size1).orEmpty().trim()

    /** Short text for lists and the print log. */
    val description: String
        get() = listOfNotNull(brand_descr, arktx, size.ifBlank { null })
            .map { it.trim() }.filter { it.isNotBlank() }
            .joinToString(" | ").ifBlank { "Producto sin descripción" }
}

/** One label sent to a printer (kept for the on-screen history and the log file). */
data class PrintHistoryEntry(
    val id: String,
    val timeMillis: Long,
    val lpn: String,
    val printerType: String,            // "RFID", "Normal", "Normal doble"
    val description: String,
    val ean: String,
    val gtin14: String,
    val epc: String,
    val serial: String,
    val sentOk: Boolean,
    val zpl: String,
    val diagnostic: String,
)

/** Everything the job needs from Configuración, read once at the start of the LPN. */
data class PrintSetup(
    val normal: PrinterVisualConfig,
    val rfid: PrinterVisualConfig,
    val layout: PrintLayoutOption,
    val normalLayout: NormalLabelLayoutOption,
    val autoCalibrateRfid: Boolean,
)
