package com.aswgroup.rfidinventory.print

import com.aswgroup.rfidinventory.reader.Sgtin96
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prints one LPN, with the same rules as the old RFIDPrinterApp:
 *  1. Articles WITHOUT the SAP RFID flag go first to the RFID printer: one label per unit, each with an
 *     SGTIN-96 encoded. Before the first label the queue is cleared (~JA) and, if enabled, the RFID
 *     media is calibrated once.
 *  2. After every RFID label the printer is asked for "rfid.error.response"; only "RFID OK" counts.
 *     The first failure stops the batch and the normal labels are NOT printed (no half-labelled LPN).
 *  3. Then the articles WITH the flag go to the normal printer (simple or double layout).
 *
 * epcsFor(i) gives the EPCs (hex) for items[i]; exactly those EPCs are written on the tags.
 */
class LabelPrintJob(
    private val lpn: String,
    private val items: List<PriceItem>,
    private val setup: PrintSetup,
    private val port: PrinterPort,
    private val epcsFor: (Int) -> List<String>,
    private val onProgress: (done: Int, total: Int, text: String) -> Unit = { _, _, _ -> },
    private val cancelled: () -> Boolean = { false },
) {
    data class Event(val timeMillis: Long, val phase: String, val status: String, val detail: String)

    data class Result(
        val lpn: String,
        val ok: Boolean,
        val message: String,
        val entries: List<PrintHistoryEntry>,
        val events: List<Event>,
        val plannedRfid: Int,
        val plannedNormal: Int,
    )

    private val entries = mutableListOf<PrintHistoryEntry>()
    private val events = mutableListOf<Event>()
    private val startedAt = System.currentTimeMillis()
    private var counter = 0
    private var done = 0
    private var total = 0
    private var allOk = true
    private var stopMessage: String? = null

    /** Records the error and stops the rest of the batch. */
    private fun stop(phase: String, status: String, msg: String) {
        allOk = false
        stopMessage = msg
        event(phase, status, msg)
    }

    private fun event(phase: String, status: String, detail: String) {
        events += Event(System.currentTimeMillis(), phase, status, detail)
    }

    private fun entry(item: PriceItem, type: String, zpl: String, ok: Boolean, diag: String, epc: String = "", serial: String = "") =
        PrintHistoryEntry(
            id = "${startedAt}_${counter++}", timeMillis = System.currentTimeMillis(), lpn = lpn,
            printerType = type, description = item.description, ean = item.ean.orEmpty(),
            gtin14 = item.ean?.let { gtin14Of(it) }.orEmpty(), epc = epc, serial = serial,
            sentOk = ok, zpl = zpl, diagnostic = diag,
        )

    fun run(): Result {
        val printable = items.withIndex().filter { it.value.qty > 0 }
        val rfidItems = printable.filter { it.value.needsRfidLabel }
        val normalItems = printable.filter { !it.value.needsRfidLabel }
        val plannedRfid = rfidItems.sumOf { it.value.qty }
        val plannedNormal = normalItems.sumOf { it.value.qty }
        total = plannedRfid + plannedNormal

        event("Planificación", "INFO", "LPN ${lpn.ifBlank { "-" }}. Orden: $plannedRfid etiquetas RFID primero y $plannedNormal normales después.")

        // ---------------------------------------------------------------- RFID phase
        if (rfidItems.isNotEmpty()) {
            val ip = setup.rfid.ip.trim()
            val prepError = if (ip.isBlank()) "No se inició la impresión: falta la IP de la impresora RFID." else prepareRfid(ip)
            if (prepError != null) stop("Preparación RFID", "ERROR", prepError)
            loop@ for ((index, item) in rfidItems) {
                if (stopMessage != null) break
                val epcs = epcsFor(index)
                if (epcs.size < item.qty) {
                    stop("Impresión RFID", "ERROR", "Faltan EPC para el EAN ${item.ean.orEmpty()} (${epcs.size} de ${item.qty}).")
                    break
                }
                for (copy in 0 until item.qty) {
                    if (cancelled()) {
                        stop("Impresión RFID", "CANCELADO", "Impresión cancelada por el usuario.")
                        break@loop
                    }
                    val epc = epcs[copy]
                    onProgress(done, total, "RFID ${done + 1} de $total · EAN ${item.ean.orEmpty()}")
                    val decoded = Sgtin96.decode(epc)
                    if (decoded == null) {
                        stop("Impresión RFID", "ERROR", "EPC inválido para el EAN ${item.ean.orEmpty()}: $epc")
                        break@loop
                    }
                    val (zpl, verify) = try {
                        val z = ZplGenerator.generarZplRfid(
                            item = item, serial = decoded.serial, companyPrefixDigits = decoded.companyPrefix.length,
                            configRfid = setup.rfid, printLayout = setup.layout, epcHex = decoded.epc,
                        )
                        z to port.sendRfidAndVerify(ip, z)
                    } catch (e: Exception) {
                        "" to RfidPrintVerification(sent = false, error = "Error técnico: ${detail(e)}", diagnostic = "Etapa: generación/envío ZPL RFID. ${detail(e)}")
                    }
                    val ok = verify.confirmed
                    entries += entry(
                        item, "RFID", zpl, ok,
                        verify.diagnostic ?: verify.error ?: "Etapa: verificación RFID. Sin detalle adicional.",
                        epc = decoded.epc, serial = decoded.serial.toString(),
                    ).copy(gtin14 = decoded.gtin14)
                    done++
                    if (!ok) {
                        event("Impresión RFID", "ERROR", "EAN ${item.ean.orEmpty()}. ${verify.diagnostic ?: verify.error.orEmpty()}")
                        stop("Impresión RFID", "DETENIDO", "Lote RFID detenido en EAN ${item.ean.orEmpty().ifBlank { "sin EAN" }}." +
                            (verify.error?.let { " $it" } ?: ""))
                        break@loop
                    }
                }
            }
            if (stopMessage == null) event("Impresión RFID", "OK", "$plannedRfid etiquetas RFID confirmadas (RFID OK).")
        }

        // ---------------------------------------------------------------- normal phase
        if (stopMessage != null && normalItems.isNotEmpty()) {
            event("Impresión normal", "OMITIDO", "Se omitieron $plannedNormal etiquetas normales porque la fase RFID no terminó confirmada.")
        } else if (normalItems.isNotEmpty()) {
            val ip = setup.normal.ip.trim()
            if (ip.isBlank()) {
                stop("Impresión normal", "ERROR", "Falta la IP de la impresora normal: no se imprimieron $plannedNormal etiquetas.")
            } else if (setup.normalLayout == NormalLabelLayoutOption.DOUBLE) {
                if (!printNormalDouble(ip, normalItems.map { it.value })) allOk = false
            } else {
                loop@ for ((_, item) in normalItems) {
                    repeat(item.qty) {
                        if (stopMessage != null) return@repeat
                        if (cancelled()) {
                            stop("Impresión normal", "CANCELADO", "Impresión cancelada por el usuario.")
                            return@repeat
                        }
                        onProgress(done, total, "Normal ${done + 1} de $total · EAN ${item.ean.orEmpty()}")
                        val (zpl, send) = try {
                            val z = ZplGenerator.generarZplNormal(item = item, companyPrefixDigits = 7, configNormal = setup.normal, printLayout = setup.layout)
                            z to port.send(ip, z)
                        } catch (e: Exception) {
                            "" to PrinterSendResult(false, "Error técnico: ${detail(e)}")
                        }
                        if (!send.sent) allOk = false
                        entries += entry(item, "Normal", zpl, send.sent,
                            if (send.sent) "Etapa: envío ZPL normal. La impresora aceptó el ZPL por TCP (sin confirmación física)."
                            else "Etapa: envío ZPL normal. ${send.diagnostic.orEmpty()}".trim())
                        done++
                    }
                    if (stopMessage != null) break@loop
                }
            }
        }

        onProgress(done, total, "")
        val failed = entries.count { !it.sentOk }
        val stopped = stopMessage
        val message = when {
            stopped != null -> stopped
            allOk -> "Impresión completada: $done etiquetas" + if (plannedRfid > 0) " ($plannedRfid RFID confirmadas)." else "."
            else -> "Impresión con errores: $failed de ${entries.size} etiquetas fallaron."
        }
        return Result(lpn, allOk && stopped == null, message, entries.toList(), events.toList(), plannedRfid, plannedNormal)
    }

    /** ~JA once per batch, then the optional RFID calibration. Returns an error text or null. */
    private fun prepareRfid(ip: String): String? {
        onProgress(0, total, "Preparando impresora RFID…")
        val clear = port.clearQueue(ip)
        if (!clear.sent) return "No se pudo limpiar la cola de la impresora RFID. ${clear.diagnostic.orEmpty()}".trim()
        event("Preparación RFID", "OK", "Cola de formatos RFID limpiada (~JA).")
        if (setup.autoCalibrateRfid) {
            onProgress(0, total, "Calibrando etiquetas RFID…")
            val cal = port.calibrate(ip)
            if (!cal.confirmed) return "No se pudo confirmar la calibración RFID. ${cal.error.orEmpty()}".trim()
            event("Calibración RFID", "OK", cal.diagnostic ?: "Calibración confirmada.")
        } else {
            event("Calibración RFID", "INFO", "Calibración automática desactivada.")
        }
        try { Thread.sleep(250L) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return "Se interrumpió la preparación de la impresora RFID."
        }
        return null
    }

    /** Double layout: two labels per row, sent as one ZPL per row (old generarZplNormalDobleLote). */
    private fun printNormalDouble(ip: String, list: List<PriceItem>): Boolean {
        val expanded = list.flatMap { item -> List(item.qty) { item } }
        val rows = try {
            ZplGenerator.generarZplNormalDobleLote(items = list, companyPrefixDigits = 7, configNormal = setup.normal, printLayout = setup.layout)
        } catch (e: Exception) {
            event("Impresión normal doble", "ERROR", "No se pudo generar el ZPL. ${detail(e)}")
            return false
        }
        var ok = true
        var label = 0
        for (zpl in rows) {
            if (cancelled()) {
                stop("Impresión normal doble", "CANCELADO", "Impresión cancelada por el usuario.")
                return false
            }
            onProgress(done, total, "Normal ${done + 1} de $total (doble)")
            val send = try { port.send(ip, zpl) } catch (e: Exception) { PrinterSendResult(false, detail(e)) }
            if (!send.sent) ok = false
            val diag = if (send.sent) "Etapa: envío ZPL normal doble. Aceptado por TCP."
            else "Etapa: envío ZPL normal doble. ${send.diagnostic.orEmpty()}".trim()
            repeat(2) {
                val item = expanded.getOrNull(label++) ?: return@repeat
                entries += entry(item, "Normal doble", zpl, send.sent, diag)
                done++
            }
        }
        return ok
    }

    companion object {
        private const val MAX_SERIAL = (1L shl 38) - 1
        private val random = SecureRandom()

        private fun detail(e: Throwable) = e.message?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "${e.javaClass.simpleName}: $it" } ?: e.javaClass.simpleName

        private fun gtin14Of(ean: String): String? = Sgtin96.normalizeGtin(ean)

        /** Checks before printing. Returns the reason not to print, or null when the list is OK. */
        fun validate(list: List<PriceItem>): String? {
            val printable = list.filter { it.qty > 0 }
            if (printable.isEmpty()) return "No hay productos seleccionados para imprimir."
            printable.firstOrNull { it.eanHadNonDigits && it.ean.isNullOrBlank() }?.let {
                return "No se puede imprimir: el EAN recibido de SAP no contiene números (${it.description})."
            }
            printable.firstOrNull { it.needsRfidLabel && (it.ean.isNullOrBlank() || gtin14Of(it.ean) == null) }?.let {
                return "No se puede grabar RFID: EAN inválido \"${it.ean.orEmpty()}\" (${it.description})."
            }
            return null
        }

        /** Random 38-bit serials (never 0, never repeated in the batch), like the old app. */
        fun randomEpcs(gtin14: String, prefixLen: Int, qty: Int, used: HashSet<Long>): List<String> =
            List(qty) {
                var serial: Long
                do { serial = (random.nextLong() ushr 1) % MAX_SERIAL } while (serial <= 0L || !used.add(serial))
                Sgtin96.encode(gtin14, prefixLen, serial, filter = 1)
            }

        private fun date(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))

        /** Text log saved in Descargas/InventarioRFID (same sections as the old app's log). */
        fun logText(r: Result): String = buildString {
            val okRfid = r.entries.count { it.printerType == "RFID" && it.sentOk }
            val okNormal = r.entries.count { it.printerType != "RFID" && it.sentOk }
            appendLine("LOG IMPRESION RFID - ASW-RFID")
            appendLine("Fecha: ${date(System.currentTimeMillis())}")
            appendLine("LPN: ${r.lpn.ifBlank { "-" }}")
            appendLine("Resultado: ${if (r.ok) "OK" else "CON ERRORES"}")
            appendLine("Mensaje: ${r.message}")
            appendLine("Orden de envío: RFID primero; normales después de confirmar la fase RFID.")
            appendLine("Etiquetas planificadas: ${r.plannedRfid + r.plannedNormal} (RFID: ${r.plannedRfid} | Normal: ${r.plannedNormal})")
            appendLine("Procesadas: ${r.entries.size} | RFID confirmadas: $okRfid | Normales aceptadas por TCP: $okNormal | Errores: ${r.entries.count { !it.sentOk }}")
            appendLine()
            appendLine("EVENTOS DEL LOTE")
            r.events.forEach { appendLine("${date(it.timeMillis)} | ${it.status} | ${it.phase}"); appendLine("   ${it.detail}") }
            appendLine()
            appendLine("RESUMEN")
            r.entries.forEachIndexed { i, e ->
                appendLine("${i + 1}. ${if (e.sentOk) "OK" else "ERROR"} | ${e.printerType}")
                appendLine("   EPC: ${e.epc.ifBlank { "-" }}")
                appendLine("   GTIN: ${e.gtin14.ifBlank { "-" }}")
                appendLine("   EAN: ${e.ean.ifBlank { "-" }}")
                appendLine("   Serial: ${e.serial.ifBlank { "-" }}")
                appendLine("   Producto: ${e.description}")
                appendLine("   Diagnóstico: ${e.diagnostic.ifBlank { "Sin detalle adicional." }}")
            }
            appendLine()
            appendLine("ZPL ENVIADO")
            r.entries.forEachIndexed { i, e ->
                appendLine("--- Etiqueta ${i + 1} | ${e.printerType} | ${if (e.sentOk) "OK" else "ERROR"} ---")
                appendLine(e.zpl)
                appendLine()
            }
        }
    }
}
