package com.aswgroup.rfidinventory.scan

/**
 * Rule applied to every barcode scan of the app (Configuración → Escáner de código de barras):
 * trims the scan and, when [stripZeros], removes ALL leading zeros ("0012345678905" → "12345678905"; "000" → "0").
 */
fun cleanScan(raw: String, stripZeros: Boolean): String {
    val t = raw.trim()
    return if (stripZeros && t.startsWith("0")) t.trimStart('0').ifEmpty { "0" } else t
}
