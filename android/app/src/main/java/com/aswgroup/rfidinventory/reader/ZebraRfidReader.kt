package com.aswgroup.rfidinventory.reader

import android.content.Context
import android.content.Intent
import android.util.Log
import com.zebra.rfid.api3.BEEPER_VOLUME
import com.zebra.rfid.api3.DYNAMIC_POWER_OPTIMIZATION
import com.zebra.rfid.api3.ENUM_TRANSPORT
import com.zebra.rfid.api3.ENUM_NEW_KEYLAYOUT_TYPE
import com.zebra.rfid.api3.ENUM_TRIGGER_MODE
import com.zebra.rfid.api3.HANDHELD_TRIGGER_EVENT_TYPE
import com.zebra.rfid.api3.HANDHELD_TRIGGER_TYPE
import com.zebra.rfid.api3.INVENTORY_STATE
import com.zebra.rfid.api3.MEMORY_BANK
import com.zebra.rfid.api3.OperationFailureException
import com.zebra.rfid.api3.RFIDReader
import com.zebra.rfid.api3.ReaderDevice
import com.zebra.rfid.api3.Readers
import com.zebra.rfid.api3.RfidEventsListener
import com.zebra.rfid.api3.RfidReadEvents
import com.zebra.rfid.api3.RfidStatusEvents
import com.zebra.rfid.api3.SESSION
import com.zebra.rfid.api3.SL_FLAG
import com.zebra.rfid.api3.START_TRIGGER_TYPE
import com.zebra.rfid.api3.STATUS_EVENT_TYPE
import com.zebra.rfid.api3.STOP_TRIGGER_TYPE
import com.zebra.rfid.api3.TagAccess
import com.zebra.rfid.api3.TriggerInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "ZebraRfidReader"

/**
 * Zebra RFD40 (and RFD90) sled on a TC22, via Zebra RFID SDK for Android 2.0.5.297 (com.zebra.rfid.api3).
 *
 * - Tries every transport (eConnex/USB service, serial service, Bluetooth, all) and prefers an "RFD4" device.
 * - Reconnects automatically after a disconnection (sled removed, battery swap).
 * - All SDK calls that block run on Dispatchers.IO.
 */
class ZebraRfidReader(private val context: Context) : RfidReader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _status = MutableStateFlow<ReaderStatus>(ReaderStatus.Disconnected)
    override val status = _status.asStateFlow()
    private val _busy = MutableStateFlow(false)
    override val busy = _busy.asStateFlow()
    override val tags = MutableSharedFlow<List<TagRead>>(extraBufferCapacity = 512)
    override val trigger = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    override val proximity = MutableSharedFlow<Int>(extraBufferCapacity = 64)

    private var readers: Readers? = null
    private var device: ReaderDevice? = null
    @Volatile private var reader: RFIDReader? = null
    @Volatile private var locating = false
    @Volatile private var wantConnected = false
    private var powerDbm = 30
    @Volatile private var appliedPower = -1
    private var mode = ReadMode.REREAD_ALL

    private val listener = object : RfidEventsListener {
        override fun eventReadNotify(e: RfidReadEvents?) {
            val r = reader ?: return
            try {
                val data = r.Actions.getReadTags(500) ?: return
                if (locating) {
                    data.forEach { t -> if (t.isContainsLocationInfo) proximity.tryEmit(t.LocationInfo.relativeDistance.toInt()) }
                } else {
                    tags.tryEmit(data.mapNotNull { t -> t.tagID?.let { TagRead(it, t.peakRSSI.toInt()) } })
                }
            } catch (ex: Exception) {
                Log.e(TAG, "eventReadNotify", ex)
            }
        }

        override fun eventStatusNotify(e: RfidStatusEvents?) {
            val d = e?.StatusEventData ?: return
            when (d.statusEventType) {
                STATUS_EVENT_TYPE.HANDHELD_TRIGGER_EVENT -> {
                    // The lower trigger scans barcodes (TC22 scanner): only the RFID trigger starts/stops RFID here.
                    val type = runCatching { d.HandheldTriggerEventData.handheldTriggerType }.getOrNull()
                    if (type == HANDHELD_TRIGGER_TYPE.HANDHELD_TRIGGER_SCAN) return
                    val ev = d.HandheldTriggerEventData.handheldEvent
                    if (ev == HANDHELD_TRIGGER_EVENT_TYPE.HANDHELD_TRIGGER_PRESSED) trigger.tryEmit(true)
                    else if (ev == HANDHELD_TRIGGER_EVENT_TYPE.HANDHELD_TRIGGER_RELEASED) trigger.tryEmit(false)
                }
                STATUS_EVENT_TYPE.DISCONNECTION_EVENT -> {
                    Log.w(TAG, "Disconnected")
                    reader = null
                    _busy.value = false
                    _status.value = ReaderStatus.Disconnected
                    if (wantConnected) scope.launch { delay(3000); connect() }
                }
                STATUS_EVENT_TYPE.BATTERY_EVENT -> {
                    val cur = _status.value
                    if (cur is ReaderStatus.Connected) _status.value = cur.copy(battery = d.BatteryData.level)
                }
                else -> Unit
            }
        }
    }

    override suspend fun connect() = withContext(Dispatchers.IO) {
        lock.withLock {
            wantConnected = true
            if (reader?.isConnected == true) return@withLock
            _status.value = ReaderStatus.Connecting
            try {
                releaseQuietly()
                val found = findDevice()
                if (found == null) {
                    _status.value = ReaderStatus.Error("No se encontró el RFD40.\n• Verifique que esté encendido y acoplado al TC22\n• Presione Reintentar")
                    return@withLock
                }
                device = found
                val r = found.rfidReader ?: error("getRFIDReader() devolvió null")
                if (!r.isConnected) r.connect()
                configure(r)
                reader = r
                _status.value = ReaderStatus.Connected(found.name)
                reenableBarcodeScanner()
                Log.i(TAG, "Connected to ${found.name}")
            } catch (e: OperationFailureException) {
                Log.e(TAG, "connect", e)
                _status.value = ReaderStatus.Error("Fallo: ${e.results} ${e.vendorMessage ?: ""}")
            } catch (e: Exception) {
                Log.e(TAG, "connect", e)
                _status.value = ReaderStatus.Error("Error: ${e.message}")
            }
        }
    }

    /**
     * While the RFID SDK takes over the sled, DataWedge sometimes leaves the barcode scanner disabled until the
     * app is left and opened again. Once the RFD40 is connected, ask DataWedge to enable it again.
     */
    private fun reenableBarcodeScanner() {
        runCatching {
            context.sendBroadcast(
                Intent("com.symbol.datawedge.api.ACTION")
                    .putExtra("com.symbol.datawedge.api.SCANNER_INPUT_PLUGIN", "ENABLE_PLUGIN")
            )
        }.onFailure { Log.w(TAG, "DataWedge ENABLE_PLUGIN", it) }
    }

    private fun findDevice(): ReaderDevice? {
        // RFD40 attached to a TC22 shows up through the service transports; Bluetooth covers paired sleds.
        val order = listOf(ENUM_TRANSPORT.SERVICE_USB, ENUM_TRANSPORT.SERVICE_SERIAL, ENUM_TRANSPORT.BLUETOOTH, ENUM_TRANSPORT.ALL)
        for (t in order) {
            try {
                val rs = Readers(context, t)
                val list = rs.GetAvailableRFIDReaderList()
                Log.i(TAG, "$t: ${list?.size ?: 0} reader(s) ${list?.joinToString { it.name }}")
                if (!list.isNullOrEmpty()) {
                    readers = rs
                    return list.firstOrNull { it.name.startsWith("RFD4") } ?: list[0]
                }
                rs.Dispose()
            } catch (e: Exception) {
                Log.w(TAG, "transport $t failed: ${e.message}")
            }
        }
        return null
    }

    private fun configure(r: RFIDReader) {
        r.Events.addEventsListener(listener)
        r.Events.setHandheldEvent(true)
        r.Events.setTagReadEvent(true)
        r.Events.setAttachTagDataWithReadEvent(false)
        r.Events.setReaderDisconnectEvent(true)
        r.Events.setBatteryEvent(true)
        // Trigger is used for RFID (not the barcode imager); the app decides what the trigger does.
        r.Config.setTriggerMode(ENUM_TRIGGER_MODE.RFID_MODE, true)
        // RFID_MODE alone sends BOTH triggers of the RFD40 to RFID, also in other apps (it is saved in the sled),
        // so the barcode scanner never worked from the trigger. Upper trigger = RFID, lower trigger = TC22 barcode
        // scanner (DataWedge), in every app.
        runCatching { r.Config.setKeylayoutType(ENUM_NEW_KEYLAYOUT_TYPE.RFID, ENUM_NEW_KEYLAYOUT_TYPE.TERMINAL_SCAN) }
            .onFailure { Log.w(TAG, "setKeylayoutType (sled firmware without trigger mapping?)", it) }
        val ti = TriggerInfo()
        ti.StartTrigger.setTriggerType(START_TRIGGER_TYPE.START_TRIGGER_TYPE_IMMEDIATE)
        ti.StopTrigger.setTriggerType(STOP_TRIGGER_TYPE.STOP_TRIGGER_TYPE_IMMEDIATE)
        r.Config.setStartTrigger(ti.StartTrigger)
        r.Config.setStopTrigger(ti.StopTrigger)
        r.Actions.PreFilters.deleteAll()
        runCatching { r.Config.setBeeperVolume(BEEPER_VOLUME.QUIET_BEEP) }
        // Unique Tag Report ON: within a count the sled reports each EPC only once (no repeated reads).
        // Its memory survives between inventories, so it is reset at the start of every count (resetSeenTags).
        resetUniqueTagReport(r)
        // Dynamic power optimization lowers power when few new tags are seen; off = more complete counts.
        runCatching { r.Config.setDPOState(DYNAMIC_POWER_OPTIMIZATION.DISABLE) }.onFailure { Log.w(TAG, "setDPOState", it) }
        // Start every inventory with an empty tag buffer in the SDK.
        runCatching {
            val ts = r.Config.tagStorageSettings
            ts.discardTagsOnInventoryStop(true)
            r.Config.setTagStorageSettings(ts)
        }.onFailure { Log.w(TAG, "tagStorageSettings", it) }
        applyTo(r)
    }

    private fun applyTo(r: RFIDReader) {
        // Power: the SDK takes an index into the reader's power table (values in 1/10 dBm on RFD40).
        val levels = r.ReaderCapabilities.transmitPowerLevelValues
        if (levels != null && levels.isNotEmpty()) {
            val target = powerDbm * 10
            var idx = levels.indexOfFirst { it >= target }
            if (idx < 0) idx = levels.lastIndex
            val rf = r.Config.Antennas.getAntennaRfConfig(1)
            rf.setTransmitPowerIndex(idx)
            rf.setrfModeTableIndex(0)
            rf.setTari(0)
            r.Config.Antennas.setAntennaRfConfig(1, rf)
            appliedPower = powerDbm
        }
        applySingulation(r)
    }

    private fun applySingulation(r: RFIDReader) {
        val s = r.Config.Antennas.getSingulationControl(1)
        // S0 + target A: every tag answers every round (tags read in a previous count are always read again).
        // S1 + A/B flip: faster in dense areas, and alternating targets means no tag stays "already read".
        if (mode == ReadMode.FAST_COUNT) {
            s.setSession(SESSION.SESSION_S1)
            s.Action.setInventoryState(INVENTORY_STATE.INVENTORY_STATE_AB_FLIP)
        } else {
            s.setSession(SESSION.SESSION_S0)
            s.Action.setInventoryState(INVENTORY_STATE.INVENTORY_STATE_A)
        }
        s.Action.setSLFlag(SL_FLAG.SL_ALL)
        r.Config.Antennas.setSingulationControl(1, s)
    }

    override suspend fun setPower(dbm: Int): Unit = withContext(Dispatchers.IO) {
        val r = reader ?: return@withContext
        val v = dbm.coerceIn(10, 30)
        if (v == appliedPower) return@withContext   // already set: no delay before reading
        lock.withLock {
            powerDbm = v
            runCatching { if (!_busy.value) applyTo(r) }.onFailure { Log.w(TAG, "setPower", it) }
            Unit
        }
    }

    override fun applySettings(powerDbm: Int, mode: ReadMode) {
        this.powerDbm = powerDbm.coerceIn(10, 30)
        this.mode = mode
        val r = reader ?: return
        scope.launch { runCatching { if (!_busy.value) applyTo(r) }.onFailure { Log.w(TAG, "applySettings", it) } }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        lock.withLock {
            wantConnected = false
            releaseQuietly()
            _status.value = ReaderStatus.Disconnected
        }
    }

    private fun releaseQuietly() {
        runCatching { reader?.Events?.removeEventsListener(listener) }
        runCatching { reader?.disconnect() }
        runCatching { readers?.Dispose() }
        reader = null
        readers = null
        _busy.value = false
        appliedPower = -1
    }

    override fun startInventory() {
        val r = reader ?: return
        if (_busy.value) return
        locating = false
        runCatching { r.Actions.Inventory.perform() }
            .onSuccess { _busy.value = true }
            .onFailure { Log.e(TAG, "inventory.perform", it) }
    }

    /** Clears the sled's list of already-reported tags: turn Unique Tag Report off and on again + purge. */
    private fun resetUniqueTagReport(r: RFIDReader) {
        runCatching { r.Actions.purgeTags() }
        runCatching { r.Config.setUniqueTagReport(false) }.onFailure { Log.w(TAG, "UTR off", it) }
        runCatching { r.Config.setUniqueTagReport(true) }.onFailure { Log.w(TAG, "UTR on", it) }
    }

    override suspend fun resetSeenTags(): Unit = withContext(Dispatchers.IO) {
        val r = reader ?: return@withContext
        lock.withLock {
            if (_busy.value) { runCatching { r.Actions.Inventory.stop() }; _busy.value = false }
            resetUniqueTagReport(r)
            Log.i(TAG, "Unique tag report reset")
            Unit
        }
    }

    override suspend fun setRepeatReads(on: Boolean): Unit = withContext(Dispatchers.IO) {
        val r = reader ?: return@withContext
        lock.withLock {
            if (on) runCatching { r.Config.setUniqueTagReport(false) }.onFailure { Log.w(TAG, "UTR off", it) }
            else resetUniqueTagReport(r)   // back to one report per tag (count mode), with a clean list
            Unit
        }
    }

    override fun stopInventory() {
        val r = reader ?: return
        runCatching { r.Actions.Inventory.stop() }
        _busy.value = false
    }

    override fun startLocate(epc: String, mask: String?) {
        val r = reader ?: return
        if (_busy.value) return
        locating = true
        runCatching { r.Actions.TagLocationing.Perform(epc, mask, null) }
            .onSuccess { _busy.value = true }
            .onFailure { locating = false; Log.e(TAG, "locate", it) }
    }

    override fun stopLocate() {
        val r = reader ?: return
        runCatching { r.Actions.TagLocationing.Stop() }
        locating = false
        _busy.value = false
    }

    override suspend fun writeEpc(currentEpc: String, newEpc: String): Result<Unit> = withContext(Dispatchers.IO) {
        val r = reader ?: return@withContext Result.failure(IllegalStateException("Lector no conectado"))
        runCatching {
            require(newEpc.length == 24) { "El EPC nuevo debe tener 24 caracteres hex" }
            val params = TagAccess().WriteAccessParams()
            params.setMemoryBank(MEMORY_BANK.MEMORY_BANK_EPC)
            params.setOffset(2)                 // word 2: EPC starts after CRC (0) and PC (1)
            params.setWriteData(newEpc)
            params.setWriteDataLength(newEpc.length / 4)   // in 16-bit words (6 for 96 bits)
            params.setAccessPassword(0)
            r.Actions.TagAccess.writeWait(currentEpc, params, null, null)
        }
    }
}
