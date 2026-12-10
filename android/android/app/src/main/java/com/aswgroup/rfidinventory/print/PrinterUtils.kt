package com.aswgroup.rfidinventory.print



import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

data class PrinterSendResult(
    val sent: Boolean,
    val diagnostic: String? = null
)

data class RfidPrintVerification(
    val sent: Boolean,
    val rfidStatus: String? = null,
    val error: String? = null,
    val diagnostic: String? = null
) {
    val confirmed: Boolean
        get() = sent && rfidStatus?.contains("RFID OK", ignoreCase = true) == true
}

data class RfidCalibrationResult(
    val commandSent: Boolean,
    val printerResponded: Boolean = false,
    val programPosition: String? = null,
    val error: String? = null,
    val diagnostic: String? = null
) {
    /**
     * The printer accepted the calibration command and answered again after
     * the calibration wait.  A physical test print is still needed to verify
     * the media loaded in the printer.
     */
    val confirmed: Boolean
        get() = commandSent && printerResponded
}

private data class PrinterQueryResult(
    val response: String? = null,
    val diagnostic: String? = null
)

object PrinterUtils {
    /**
     * Sends a ZPL format and keeps the transport failure detail for the print
     * log. A successful TCP send only confirms receipt by the printer socket;
     * it does not confirm physical printing or RFID encoding.
     */
    fun sendZplToPrinterDetailed(
        ip: String,
        zpl: String,
        port: Int = 9100,
        timeoutMs: Int = 6000
    ): PrinterSendResult {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutMs)
                val out: OutputStream = sock.getOutputStream()
                out.write(zpl.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            PrinterSendResult(sent = true)
        } catch (error: Exception) {
            PrinterSendResult(
                sent = false,
                diagnostic = "Conexion TCP $ip:$port: ${exceptionDetail(error)}"
            )
        }
    }

    fun sendZplToPrinter(ip: String, zpl: String, port: Int = 9100, timeoutMs: Int = 6000): Boolean {
        return sendZplToPrinterDetailed(ip, zpl, port, timeoutMs).sent
    }

    /**
     * Zebra acknowledges a TCP write before the physical RFID encoding is done.
     * Waiting and then querying the RFID subsystem makes each app job a barrier:
     * the next product is not submitted until this tag has a confirmed result.
     */
    fun sendRfidZplAndVerify(
        ip: String,
        zpl: String,
        port: Int = 9100,
        timeoutMs: Int = 6000,
        settleMs: Long = 1200L
    ): RfidPrintVerification {
        val sendResult = sendZplToPrinterDetailed(ip, zpl, port, timeoutMs)
        if (!sendResult.sent) {
            return RfidPrintVerification(
                sent = false,
                error = "No se pudo enviar la etiqueta a la impresora RFID.",
                diagnostic = "Etapa: envio ZPL RFID. ${sendResult.diagnostic.orEmpty()}".trim()
            )
        }

        try {
            Thread.sleep(settleMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return RfidPrintVerification(
                sent = true,
                error = "Se interrumpio la espera de verificacion RFID.",
                diagnostic = "Etapa: espera de verificacion RFID. El proceso fue interrumpido antes de consultar el estado."
            )
        }

        val statusQuery = queryPrinter(
            ip = ip,
            command = "! U1 getvar \"rfid.error.response\"\r\n",
            port = port,
            timeoutMs = timeoutMs
        )
        val status = statusQuery.response

        return when {
            status.isNullOrBlank() -> RfidPrintVerification(
                sent = true,
                error = "La impresora no devolvio estado RFID.",
                diagnostic = buildString {
                    append("Etapa: consulta rfid.error.response. ")
                    append(statusQuery.diagnostic ?: "La impresora respondio vacio.")
                    append(" No permite confirmar si el tag se codifico.")
                }
            )

            status.contains("RFID OK", ignoreCase = true) -> RfidPrintVerification(
                sent = true,
                rfidStatus = status,
                diagnostic = "Etapa: verificacion RFID. Respuesta de impresora: ${status.trim()}"
            )

            else -> RfidPrintVerification(
                sent = true,
                rfidStatus = status,
                error = "RFID: ${status.trim()}",
                diagnostic = buildString {
                    append("Etapa: verificacion RFID. Respuesta de impresora: ${status.trim()}. ")
                    append(rfidFailureGuidance(status))
                }
            )
        }
    }

    /**
     * Clears only formats still buffered in the printer.  It is intentionally
     * used at the beginning of a new RFID batch, never between two labels.
     */
    fun clearQueuedFormatsDetailed(
        ip: String,
        port: Int = 9100,
        timeoutMs: Int = 6000
    ): PrinterSendResult = sendZplToPrinterDetailed(ip, "~JA\n", port, timeoutMs)

    fun clearQueuedFormats(ip: String, port: Int = 9100, timeoutMs: Int = 6000): Boolean =
        clearQueuedFormatsDetailed(ip, port, timeoutMs).sent

    /**
     * Runs Zebra's RFID media calibration through the configured network IP.
     * Calibration physically advances media, so this must run once per batch,
     * never once per label.
     */
    fun calibrateRfidTags(
        ip: String,
        port: Int = 9100,
        timeoutMs: Int = 6000,
        settleMs: Long = 8000L
    ): RfidCalibrationResult {
        val command = "! U1 setvar \"rfid.tag.calibrate\" \"run\"\r\n"
        val sendResult = sendZplToPrinterDetailed(ip, command, port, timeoutMs)
        if (!sendResult.sent) {
            return RfidCalibrationResult(
                commandSent = false,
                error = "No se pudo enviar el comando de calibracion RFID.",
                diagnostic = "Etapa: calibracion RFID. ${sendResult.diagnostic.orEmpty()}".trim()
            )
        }

        try {
            Thread.sleep(settleMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return RfidCalibrationResult(
                commandSent = true,
                error = "Se interrumpio la espera de calibracion RFID.",
                diagnostic = "Etapa: calibracion RFID. El proceso fue interrumpido antes de confirmar disponibilidad."
            )
        }

        // This read verifies that the printer is again reachable after the
        // calibration sequence.  It also records the active RFID program
        // position returned by the printer, without changing EPC data.
        val positionQuery = queryPrinter(
            ip = ip,
            command = "! U1 getvar \"rfid.position.program\"\r\n",
            port = port,
            timeoutMs = timeoutMs
        )
        val programPosition = positionQuery.response

        return if (programPosition.isNullOrBlank()) {
            RfidCalibrationResult(
                commandSent = true,
                error = "La impresora no confirmo disponibilidad despues de calibrar RFID.",
                diagnostic = buildString {
                    append("Etapa: calibracion RFID. ")
                    append(positionQuery.diagnostic ?: "La respuesta de posicion RFID fue vacia.")
                }
            )
        } else {
            RfidCalibrationResult(
                commandSent = true,
                printerResponded = true,
                programPosition = programPosition,
                diagnostic = "Etapa: calibracion RFID. Confirmada. Posicion de programacion: ${programPosition.trim()}"
            )
        }
    }

    private fun queryPrinter(
        ip: String,
        command: String,
        port: Int,
        timeoutMs: Int
    ): PrinterQueryResult {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutMs)
                sock.soTimeout = timeoutMs

                val out = sock.getOutputStream()
                out.write(command.toByteArray(Charsets.UTF_8))
                out.flush()

                readPrinterResponse(sock.getInputStream())
            }
        } catch (error: Exception) {
            PrinterQueryResult(
                diagnostic = "Consulta TCP $ip:$port: ${exceptionDetail(error)}"
            )
        }
    }

    private fun readPrinterResponse(input: InputStream): PrinterQueryResult {
        val bytes = ByteArray(512)
        val response = StringBuilder()
        var readDiagnostic: String? = null

        try {
            while (true) {
                val count = input.read(bytes)
                if (count <= 0) break
                response.append(String(bytes, 0, count, Charsets.UTF_8))

                // Zebra SGD answers are normally one short line.  A brief
                // pause lets us collect it without keeping the socket open.
                Thread.sleep(80L)
                if (input.available() == 0) break
            }
        } catch (error: SocketTimeoutException) {
            readDiagnostic = "Tiempo de espera agotado al leer la respuesta de la impresora: ${exceptionDetail(error)}"
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            readDiagnostic = "Lectura de respuesta interrumpida."
        } catch (error: Exception) {
            readDiagnostic = "No se pudo leer la respuesta de la impresora: ${exceptionDetail(error)}"
        }

        return PrinterQueryResult(
            response = response.toString().trim().ifBlank { null },
            diagnostic = readDiagnostic
        )
    }

    private fun exceptionDetail(error: Exception): String {
        val message = error.message?.trim()?.takeIf { it.isNotEmpty() }
        return if (message == null) error.javaClass.simpleName else "${error.javaClass.simpleName}: $message"
    }

    private fun rfidFailureGuidance(status: String): String {
        val normalized = status.uppercase()
        return when {
            normalized.contains("CALIBR") || normalized.contains("POSITION") ->
                "La respuesta apunta a calibracion o posicion RFID; revise la calibracion y el avance del material."

            normalized.contains("VOID") ||
                normalized.contains("TAG") ||
                normalized.contains("TRANSPONDER") ||
                normalized.contains("ENCOD") ||
                normalized.contains("WRITE") ||
                normalized.contains("READ") ->
                "La impresora reporta un fallo al codificar o verificar el tag. Revise inlay/rollo, posicion y calibracion; el codigo recibido no confirma una causa unica."

            else ->
                "La impresora reporto un estado RFID distinto de OK. Revise esta respuesta exacta antes de atribuirlo a etiqueta, calibracion o insumo."
        }
    }
}

/**
 * What the print job needs from a printer. The real one talks ZPL over TCP 9100; unit tests use a fake,
 * so the RFID-first order, the "RFID OK" barrier and the stop-on-failure rules can be checked without hardware.
 */
interface PrinterPort {
    fun send(ip: String, zpl: String): PrinterSendResult
    fun sendRfidAndVerify(ip: String, zpl: String): RfidPrintVerification
    fun clearQueue(ip: String): PrinterSendResult
    fun calibrate(ip: String): RfidCalibrationResult
}

object NetworkPrinterPort : PrinterPort {
    override fun send(ip: String, zpl: String) = PrinterUtils.sendZplToPrinterDetailed(ip.trim(), zpl)
    override fun sendRfidAndVerify(ip: String, zpl: String) = PrinterUtils.sendRfidZplAndVerify(ip.trim(), zpl)
    override fun clearQueue(ip: String) = PrinterUtils.clearQueuedFormatsDetailed(ip.trim())
    override fun calibrate(ip: String) = PrinterUtils.calibrateRfidTags(ip.trim())
}
