package com.aswgroup.rfidinventory.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aswgroup.rfidinventory.export.ExportDest
import com.aswgroup.rfidinventory.export.ExportKind
import com.aswgroup.rfidinventory.print.PrintDpiOption
import com.aswgroup.rfidinventory.print.PrintSpeedOption
import com.aswgroup.rfidinventory.print.PrinterVisualConfig
import com.aswgroup.rfidinventory.reader.ReadMode

/** Where the device is used: each type sees only its own menus and settings. */
enum class DeviceType(val label: String) { BODEGA("Bodega"), TIENDA("Tienda") }

/** All settings, stored encrypted on the device (includes the SMB password and API key). */
class Settings(context: Context) {
    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context, "secure_settings", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private fun str(k: String, d: String = "") = prefs.getString(k, d) ?: d
    private fun put(k: String, v: String) = prefs.edit().putString(k, v).apply()

    // Reader
    var useSimulator: Boolean
        get() = prefs.getBoolean("sim", false)
        set(v) = prefs.edit().putBoolean("sim", v).apply()
    // RFID power per function, 10-30 dBm (Configuración → Ajuste de Potencia RFID)
    var powerCount: Int                       // 1. Conteos de Inventario (old key "power" kept)
        get() = prefs.getInt("power", 30)
        set(v) = prefs.edit().putInt("power", v.coerceIn(10, 30)).apply()
    var powerLocate: Int                      // 2. Búsqueda de Artículo
        get() = prefs.getInt("powerLocate", 30)
        set(v) = prefs.edit().putInt("powerLocate", v.coerceIn(10, 30)).apply()
    var powerReceive: Int                     // 3. Recibir Mercancía
        get() = prefs.getInt("powerReceive", 30)
        set(v) = prefs.edit().putInt("powerReceive", v.coerceIn(10, 30)).apply()
    var powerEncode: Int                      // 4. Grabar Etiquetas (low: only the tag next to the reader)
        get() = prefs.getInt("powerEncode", 15)
        set(v) = prefs.edit().putInt("powerEncode", v.coerceIn(10, 30)).apply()
    var powerAudit: Int                       // 5. Auditar LPN (low: only the box in front, not the neighbours)
        get() = prefs.getInt("powerAudit", 18)
        set(v) = prefs.edit().putInt("powerAudit", v.coerceIn(10, 30)).apply()
    var readMode: ReadMode
        // New key so devices that had the old S1 default start on S0.
        get() = runCatching { ReadMode.valueOf(str("readMode2", ReadMode.REREAD_ALL.name)) }.getOrDefault(ReadMode.REREAD_ALL)
        set(v) = put("readMode2", v.name)

    // Server (optional)
    var serverUrl: String get() = str("server"); set(v) = put("server", v.trim())
    var apiKey: String get() = str("apiKey"); set(v) = put("apiKey", v.trim())
    val serverEnabled: Boolean get() = serverUrl.startsWith("http")

    // Windows shared folder (optional)
    var smbHost: String get() = str("smbHost"); set(v) = put("smbHost", v.trim())
    var smbShare: String get() = str("smbShare"); set(v) = put("smbShare", v.trim())
    var smbUser: String get() = str("smbUser"); set(v) = put("smbUser", v.trim())
    var smbPassword: String get() = str("smbPass"); set(v) = put("smbPass", v)
    var smbDomain: String get() = str("smbDomain"); set(v) = put("smbDomain", v.trim())
    val smbEnabled: Boolean get() = smbHost.isNotBlank() && smbShare.isNotBlank()

    // Tag encoding
    var companyPrefixLength: Int
        get() = prefs.getInt("cpLen", 7)
        set(v) = prefs.edit().putInt("cpLen", v.coerceIn(6, 12)).apply()

    /** Local serial counter per GTIN, used only when there is no server to allocate serials. */
    fun nextLocalSerials(gtin: String, count: Int): LongRange {
        val k = "serial_$gtin"
        // Start high and device-specific to reduce collisions between devices encoding offline.
        val start = prefs.getLong(k, 1_000_000L)
        prefs.edit().putLong(k, start + count).apply()
        return start until start + count
    }

    // ---------------------------------------------------------------- Store (tienda) — Conteo Inventario
    /** Server site id of this device's store; -1 = not chosen. */
    var storeId: Int get() = prefs.getInt("storeId", -1); set(v) = prefs.edit().putInt("storeId", v).apply()
    var storeName: String get() = str("storeName"); set(v) = put("storeName", v)
    /** Local session of the Conteo Inventario in progress (resumed when the screen is opened again); -1 = none. */
    var inventorySession: Long get() = prefs.getLong("invSession", -1L); set(v) = prefs.edit().putLong("invSession", v).apply()

    // ---------------------------------------------------------------- Label printing (Imprimir Etiquetas)
    // SAP Integration Suite service that returns the articles of an LPN. User and password are entered
    // here and kept encrypted (the old app had them written in its code).
    var lpnUrl: String get() = str("lpnUrl", DEFAULT_LPN_URL); set(v) = put("lpnUrl", v.trim())
    var lpnUser: String get() = str("lpnUser"); set(v) = put("lpnUser", v.trim())
    var lpnPassword: String get() = str("lpnPass"); set(v) = put("lpnPass", v)

    /** Calibrate the RFID printer once at the start of each LPN (old app default: on). */
    var autoCalibrateRfid: Boolean
        get() = prefs.getBoolean("autoCal", true)
        set(v) = prefs.edit().putBoolean("autoCal", v).apply()
    // Identificar RFID → Exportar (CSV), chosen once here; the Exportar button uses it without asking.
    var exportKind: ExportKind
        get() = runCatching { ExportKind.valueOf(str("exportKind", ExportKind.EAN.name)) }.getOrDefault(ExportKind.EAN)
        set(v) = put("exportKind", v.name)
    var exportDest: ExportDest
        get() = runCatching { ExportDest.valueOf(str("exportDest", ExportDest.DOWNLOADS.name)) }.getOrDefault(ExportDest.DOWNLOADS)
        set(v) = put("exportDest", v.name)
    var exportIncludeNoEan: Boolean
        get() = prefs.getBoolean("exportNoEan", false)
        set(v) = prefs.edit().putBoolean("exportNoEan", v).apply()

    /** Bodega or Tienda: decides which menus and settings this device shows. null = not chosen yet (first start). */
    var deviceType: DeviceType?
        get() = str("deviceType").let { v -> DeviceType.entries.firstOrNull { it.name == v } }
        set(v) = put("deviceType", v?.name ?: "")

    /** Barcode scans: remove all leading zeros (0012345678905 → 12345678905). On by default. */
    var scanStripZeros: Boolean
        get() = prefs.getBoolean("scanStripZeros", true)
        set(v) = prefs.edit().putBoolean("scanStripZeros", v).apply()

    /** Scanning an LPN prints it right away (old "modo escáner"). */
    var printOnScan: Boolean
        get() = prefs.getBoolean("printOnScan", false)
        set(v) = prefs.edit().putBoolean("printOnScan", v).apply()

    /** rfid = true: printer with RFID labels (articles without factory tag); false: normal price-label printer. */
    fun printerConfig(rfid: Boolean): PrinterVisualConfig {
        val k = if (rfid) "prR_" else "prN_"
        val d = if (rfid) PrinterVisualConfig.rfidDefault() else PrinterVisualConfig.normalDefault()
        return PrinterVisualConfig(
            ip = str(k + "ip"),
            dpi = PrintDpiOption.fromDpi(prefs.getInt(k + "dpi", d.dpi.dotsPerInch)),
            speed = PrintSpeedOption.fromIps(prefs.getInt(k + "speed", d.speed.ips)),
            darkness = prefs.getInt(k + "dark", d.darkness).coerceIn(0, 30),
            rfid = rfid,
            labelSize = com.aswgroup.rfidinventory.print.LabelSizeOption.fromName(str(k + "size"), rfid),
        )
    }

    fun savePrinterConfig(rfid: Boolean, c: PrinterVisualConfig) {
        val k = if (rfid) "prR_" else "prN_"
        prefs.edit()
            .putString(k + "ip", c.ip.trim())
            .putInt(k + "dpi", c.dpi.dotsPerInch)
            .putInt(k + "speed", c.speed.ips)
            .putInt(k + "dark", c.darkness.coerceIn(0, 30))
            .putString(k + "size", c.labelSize.name)
            .apply()
    }

    // ---------------------------------------------------------------- Oracle WMS Cloud (Auditar LPN WMS)
    var wmsUrl: String get() = str("wmsUrl", DEFAULT_WMS_URL); set(v) = put("wmsUrl", v.trim())
    var wmsUser: String get() = str("wmsUser"); set(v) = put("wmsUser", v.trim())
    var wmsPassword: String get() = str("wmsPass"); set(v) = put("wmsPass", v)

    companion object {
        const val DEFAULT_WMS_URL = "https://a10.wms.ocs.oraclecloud.com/assa"
        const val DEFAULT_LPN_URL =
            "https://asw-integration-suite-pro-1qzxr3bc.it-cpi019-rt.cfapps.us10-002.hana.ondemand.com/http/lpn"
    }
}
