package com.aswgroup.rfidinventory

import android.annotation.SuppressLint
import android.app.Application
import android.provider.Settings.Secure
import com.aswgroup.rfidinventory.data.CountRepository
import com.aswgroup.rfidinventory.data.LocalDb
import com.aswgroup.rfidinventory.data.RfidApi
import com.aswgroup.rfidinventory.data.Settings
import com.aswgroup.rfidinventory.data.SyncService
import com.aswgroup.rfidinventory.reader.RfidReader
import com.aswgroup.rfidinventory.reader.SimulatedReader
import com.aswgroup.rfidinventory.reader.ZebraRfidReader

/** Service locator for the whole app. */
class RfidApp : Application() {
    val settings by lazy { Settings(this) }
    val db by lazy { LocalDb.get(this) }
    val repo by lazy { CountRepository(db.dao()) }

    @get:SuppressLint("HardwareIds")
    val deviceId: String by lazy { "TC22-" + (Secure.getString(contentResolver, Secure.ANDROID_ID) ?: "x").takeLast(6) }

    private var apiKey: String? = null
    private var api: RfidApi? = null
    /** Null when no server is configured (standalone mode). */
    fun api(): RfidApi? {
        if (!settings.serverEnabled) return null
        val k = settings.serverUrl + "|" + settings.apiKey
        if (api == null || apiKey != k) { api = RfidApi.create(settings.serverUrl, settings.apiKey); apiKey = k }
        return api
    }

    val sync by lazy { SyncService(db.dao(), { api() }, deviceId) }

    private var _reader: RfidReader? = null
    val reader: RfidReader
        get() = _reader ?: (if (settings.useSimulator) SimulatedReader() else ZebraRfidReader(this)).also { _reader = it }

    /** Call after changing the simulator switch. */
    suspend fun resetReader() {
        _reader?.disconnect()
        _reader = null
    }
}
