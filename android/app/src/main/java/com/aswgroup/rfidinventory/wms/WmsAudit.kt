package com.aswgroup.rfidinventory.wms

import com.aswgroup.rfidinventory.reader.Sgtin96
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Base64

/** One article of an LPN as the WMS has it (several WMS lines of the same EAN are added together). */
data class AuditLine(
    val key: String,          // GTIN-14 when the barcode is a valid EAN/UPC, else the barcode as it comes
    val ean: String,          // what to show
    val items: String,        // WMS item code(s)
    val qty: Int,             // WMS quantity
    val read: Int = 0,        // units read with RFID
) {
    val done: Boolean get() = read >= qty
    val over: Int get() = (read - qty).coerceAtLeast(0)
}

/**
 * Oracle WMS Cloud (lgfapi v10): inventory of one container (LPN).
 *   GET <base>/wms/lgfapi/v10/entity/inventory/?container_id__container_nbr=<LPN>&values_list=item_id__code,item_id__barcode,curr_qty
 * Basic Auth with the WMS user entered in Configuración (stored encrypted).
 */
class WmsClient(
    private val baseUrl: String,
    private val user: String,
    private val password: String,
    private val timeoutMs: Int = 25_000,
) {
    fun lpnLines(lpn: String): List<AuditLine> {
        val code = lpn.trim()
        require(code.isNotEmpty()) { "Escanee un LPN" }
        val rows = ArrayList<WmsRow>()
        var url: String? = inventoryUrl(code)
        var pages = 0
        while (url != null && pages++ < 50) {
            val page = parsePage(get(url))
            rows += page.rows
            url = page.next
        }
        return aggregate(rows)
    }

    /** Configuración → Probar conexión: a query that returns nothing but checks URL, user and password. */
    fun test() { parsePage(get(inventoryUrl("__ASW_RFID_TEST__") + "&page_size=1")) }

    private fun inventoryUrl(lpn: String): String {
        val base = baseUrl.trim().trimEnd('/')
        require(base.startsWith("http")) { "Falta la URL del WMS en Configuración" }
        return "$base/wms/lgfapi/v10/entity/inventory/?container_id__container_nbr=" +
            URLEncoder.encode(lpn, "UTF-8") + "&values_list=item_id__code,item_id__barcode,curr_qty"
    }

    private fun get(url: String): String {
        require(user.isNotBlank() && password.isNotEmpty()) { "Falta el usuario o la contraseña del WMS en Configuración" }
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8)))
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = conn.responseCode
            if (status == 401 || status == 403) error("El WMS rechazó el usuario o la contraseña (HTTP $status)")
            if (status !in 200..299) {
                val body = runCatching { conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull().orEmpty()
                error("El WMS respondió HTTP $status ${body.take(200)}".trim())
            }
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }

    data class WmsRow(val item: String, val barcode: String, val qty: Double)
    data class Page(val rows: List<WmsRow>, val next: String?)

    companion object {
        /** Accepts the paged answer {"results":[...],"next_page":...} and also a plain list. */
        fun parsePage(json: String): Page {
            val root = JsonParser.parseString(json.ifBlank { "[]" })
            val (arr, next) = when {
                root.isJsonArray -> root.asJsonArray to null
                root.isJsonObject -> {
                    val o = root.asJsonObject
                    (o.getAsJsonArray("results") ?: JsonArray()) to o.str("next_page")?.takeIf { it.startsWith("http") }
                }
                else -> JsonArray() to null
            }
            val rows = arr.mapNotNull { el ->
                when {
                    el.isJsonObject -> el.asJsonObject.let { o ->
                        WmsRow(o.str("item_id__code").orEmpty(), o.str("item_id__barcode").orEmpty(), o.num("curr_qty"))
                    }
                    // values_list may also come as positional lists, in the requested order
                    el.isJsonArray && el.asJsonArray.size() >= 3 -> el.asJsonArray.let { a ->
                        WmsRow(a[0].text().orEmpty(), a[1].text().orEmpty(), a[2].text()?.toDoubleOrNull() ?: 0.0)
                    }
                    else -> null
                }
            }
            return Page(rows, next)
        }

        /** One line per EAN; a valid EAN/UPC is compared as GTIN-14, so missing leading zeros do not matter. */
        fun aggregate(rows: List<WmsRow>): List<AuditLine> {
            val order = LinkedHashMap<String, AuditLine>()
            for (r in rows) {
                val raw = r.barcode.trim().ifEmpty { r.item.trim() }
                if (raw.isEmpty()) continue
                val gtin = Sgtin96.normalizeGtin(raw)
                val key = gtin ?: raw
                val qty = Math.round(r.qty).toInt()
                val prev = order[key]
                order[key] = if (prev == null) AuditLine(key, gtin?.let { Sgtin96.displayEan(it) } ?: raw, r.item.trim(), qty)
                else prev.copy(qty = prev.qty + qty, items = (prev.items.split(", ") + r.item.trim()).filter { it.isNotEmpty() }.distinct().joinToString(", "))
            }
            return order.values.toList()
        }

        private fun JsonObject.str(k: String): String? = get(k)?.text()
        private fun JsonObject.num(k: String): Double = get(k)?.text()?.toDoubleOrNull() ?: 0.0
        private fun JsonElement.text(): String? = if (isJsonNull) null else if (isJsonPrimitive) asString else toString()
    }
}

/** RFID side of the audit: each EPC counts once; it adds to its EAN line or, if the LPN does not have it, apart. */
class AuditCounter(lines: List<AuditLine>) {
    private val seen = HashSet<String>()
    private val index = lines.withIndex().associate { it.value.key to it.index }
    private val reads = IntArray(lines.size)
    val notInLpn = LinkedHashMap<String, Int>()   // EAN -> units read that the WMS does not have in this LPN
    var withoutEan = 0; private set

    /** Returns true when something new was counted. */
    fun add(epcs: List<String>): Boolean {
        var changed = false
        for (raw in epcs) {
            val epc = raw.trim().uppercase()
            if (epc.isEmpty() || !seen.add(epc)) continue
            changed = true
            val gtin = Sgtin96.decode(epc)?.gtin14
            when {
                gtin == null -> withoutEan++
                gtin in index -> reads[index.getValue(gtin)]++
                else -> { val e = Sgtin96.displayEan(gtin); notInLpn[e] = (notInLpn[e] ?: 0) + 1 }
            }
        }
        return changed
    }

    fun apply(lines: List<AuditLine>): List<AuditLine> = lines.mapIndexed { i, l -> l.copy(read = reads.getOrElse(i) { 0 }) }

    fun clear() { seen.clear(); reads.fill(0); notInLpn.clear(); withoutEan = 0 }
}
