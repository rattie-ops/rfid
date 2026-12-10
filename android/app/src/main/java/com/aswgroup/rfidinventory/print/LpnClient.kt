package com.aswgroup.rfidinventory.print

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

/**
 * SAP Integration Suite (CPI) service "lpn": GET <url> with header `lpn: <code>` and Basic Auth.
 * The answer is XML with one <PRICE> element per article.
 *
 * URL, user and password come from Configuración (stored encrypted); nothing is written in the code.
 */
class LpnClient(
    private val url: String,
    private val user: String,
    private val password: String,
    private val timeoutMs: Int = 25_000,
) {
    fun fetch(lpn: String): List<PriceItem> {
        val code = lpn.trim()
        if (code.isEmpty()) return emptyList()
        require(url.isNotBlank()) { "Falta la URL del servicio LPN en Configuración" }
        require(user.isNotBlank() && password.isNotEmpty()) { "Falta el usuario o la contraseña del servicio LPN en Configuración" }

        val conn = (URI(url.trim()).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            val basic = Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
            setRequestProperty("Authorization", "Basic $basic")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("User-Agent", "ASW-RFID")
            setRequestProperty("lpn", code)
        }
        try {
            val status = conn.responseCode
            if (status == 401 || status == 403) error("SAP rechazó el usuario o la contraseña (HTTP $status)")
            if (status !in 200..299) error("SAP respondió HTTP $status ${conn.responseMessage.orEmpty()}".trim())
            val body = conn.inputStream.use { it.readBytes() }
            return if (body.isEmpty()) emptyList() else parse(body.toString(Charsets.UTF_8))
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val TRUE_FLAGS = setOf("X", "Y", "YES", "TRUE", "1")

        /**
         * Parses the CPI answer. Tag names are compared without case and without namespace prefix.
         * Each <PRICE> starts from empty fields (the old app carried color_text and fecha over
         * from the previous article when the next one did not have them).
         */
        fun parse(xml: String): List<PriceItem> {
            val text = xml.trim().removePrefix("﻿")
            if (text.isEmpty()) return emptyList()
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                isExpandEntityReferences = false
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
            val all = doc.getElementsByTagName("*")
            val out = mutableListOf<PriceItem>()
            for (i in 0 until all.length) {
                val el = all.item(i) as? Element ?: continue
                if (local(el.nodeName) == "price") out += toItem(el)
            }
            return out
        }

        private fun local(name: String) = name.substringAfter(':').lowercase()

        private fun toItem(price: Element): PriceItem {
            val f = HashMap<String, String>()
            val kids = price.getElementsByTagName("*")
            for (i in 0 until kids.length) {
                val k = kids.item(i)
                f.putIfAbsent(local(k.nodeName), k.textContent.orEmpty())
            }
            fun v(key: String): String? = f[key]?.trim()?.ifEmpty { null }
            // SAP sometimes splits amounts over lines ("1,\n300.00"): drop all whitespace.
            fun amount(key: String): String? = f[key]?.replace(Regex("\\s+"), "")?.ifEmpty { null }

            val eanRaw = f["ean"]?.trim()
            val eanDigits = eanRaw?.filter { it in '0'..'9' }
            val qty = v("qty")?.replace(',', '.')?.toDoubleOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
            val size1 = v("size1")
            return PriceItem(
                vbeln = v("vbeln"), matnr = v("matnr"), land1 = v("land1"), spras = v("spras"),
                arktx = v("arktx"), lfimg = v("lfimg"), waerk = v("waerk"), fsh_mg_at2 = v("fsh_mg_at2"),
                size1 = size1, satnr = v("satnr"), attribute2 = v("attribute2"), brand_descr = v("brand_descr"),
                konwa = v("konwa"), kbetr2 = amount("kbetr2"), kbetr = amount("kbetr"),
                ean = eanDigits?.ifEmpty { null },
                qty = qty,
                rfid = v("rfid")?.uppercase() in TRUE_FLAGS,
                erdat = v("erdat"), item_size = size1,
                color_text = v("color_text"), fecha = v("fecha"),
                eanHadNonDigits = eanRaw != null && eanRaw.any { it !in '0'..'9' },
            )
        }
    }
}
