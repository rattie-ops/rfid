package com.aswgroup.rfidinventory.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aswgroup.rfidinventory.reader.ReadMode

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
}
