package com.aswgroup.rfidinventory.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aswgroup.rfidinventory.RfidApp
import com.aswgroup.rfidinventory.data.EncodeReq
import com.aswgroup.rfidinventory.data.LocalSession
import com.aswgroup.rfidinventory.data.SessionDto
import com.aswgroup.rfidinventory.data.SessionSummary
import com.aswgroup.rfidinventory.data.ZoneDto
import com.aswgroup.rfidinventory.export.Downloads
import com.aswgroup.rfidinventory.export.ExportFormat
import com.aswgroup.rfidinventory.export.ExportKind
import com.aswgroup.rfidinventory.export.Exports
import com.aswgroup.rfidinventory.export.SmbUploader
import com.aswgroup.rfidinventory.reader.ReaderStatus
import com.aswgroup.rfidinventory.reader.Sgtin96
import com.aswgroup.rfidinventory.reader.TagRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { MENU, COUNTS, COUNT, LOCATE, ENCODE, RECEIVE, PRINT, SETTINGS }
enum class ExportDest(val label: String) { DOWNLOADS("Guardar en Descargas"), SMB("Carpeta de red"), SHARE("Compartir…") }

data class EncodeUi(
    val gtin: String = "",
    val working: Boolean = false,
    val result: String? = null,
    val ok: Boolean? = null,
    val written: Int = 0,
)

enum class LocateMode { EAN, UID }

/** One unit of the searched EAN seen by the reader: its UID and smoothed signal. */
data class UnitSignal(val epc: String, val rssi: Int, val proximity: Int)

data class LocateUi(
    val mode: LocateMode = LocateMode.EAN,
    val target: String = "",          // EAN (mode EAN) or EPC (mode UID)
    val targetLabel: String = "",
    val proximity: Int = 0,
    val units: List<UnitSignal> = emptyList(),   // mode EAN: units detected, closest first
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app as RfidApp
    private val dao = ctx.db.dao()

    private val _screen = MutableStateFlow(Screen.MENU)
    val screen = _screen.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    val readerStatus = MutableStateFlow<ReaderStatus>(ReaderStatus.Disconnected)
    val readerBusy = MutableStateFlow(false)

    val sessions: StateFlow<List<SessionSummary>> = dao.sessions().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pendingUploads: StateFlow<Int> = dao.pendingCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val live = ctx.repo.live

    private val _active = MutableStateFlow<LocalSession?>(null)
    val active = _active.asStateFlow()
    private val _zones = MutableStateFlow<List<ZoneDto>>(emptyList())
    val zones = _zones.asStateFlow()
    private val _zone = MutableStateFlow<ZoneDto?>(null)
    val zone = _zone.asStateFlow()
    private val _serverSessions = MutableStateFlow<List<SessionDto>>(emptyList())
    val serverSessions = _serverSessions.asStateFlow()
    private val _serverProgress = MutableStateFlow<SessionDto?>(null)
    val serverProgress = _serverProgress.asStateFlow()
    private val _syncError = MutableStateFlow<String?>(null)
    val syncError = _syncError.asStateFlow()

    private val _locate = MutableStateFlow(LocateUi())
    val locate = _locate.asStateFlow()
    private val _encode = MutableStateFlow(EncodeUi())
    val encode = _encode.asStateFlow()

    private var readerJobs: List<Job> = emptyList()
    private val encodeBuffer = HashMap<String, Int>()   // EPC -> best RSSI while capturing for encoding
    @Volatile private var capturing = false

    val settings get() = ctx.settings

    init {
        bindReader()
        // UI ticker for live counts
        viewModelScope.launch { while (true) { ctx.repo.publish(); delay(250) } }
        // Background sync + server progress
        viewModelScope.launch {
            while (true) {
                if (settings.serverEnabled) {
                    _syncError.value = ctx.sync.syncOnce()
                    _active.value?.serverSessionId?.let { id ->
                        runCatching { ctx.api()!!.session(id) }.onSuccess { _serverProgress.value = it }
                    }
                }
                delay(5000)
            }
        }
        refreshServer()
    }

    // ------------------------------------------------------------------ reader
    private fun bindReader() {
        readerJobs.forEach { it.cancel() }
        val r = ctx.reader
        readerJobs = listOf(
            viewModelScope.launch { r.status.collect { readerStatus.value = it } },
            viewModelScope.launch { r.busy.collect { readerBusy.value = it } },
            viewModelScope.launch(Dispatchers.Default) {
                r.tags.collect { batch ->
                    when {
                        capturing -> captureForEncode(batch)
                        _screen.value == Screen.COUNT -> ctx.repo.onTags(batch)
                        _screen.value == Screen.LOCATE && eanSearching -> onEanSearchTags(batch)
                    }
                }
            },
            viewModelScope.launch { r.proximity.collect { p -> _locate.update { it.copy(proximity = p) } } },
            viewModelScope.launch { r.trigger.collect { pressed -> onTrigger(pressed) } },
        )
        viewModelScope.launch {
            r.connect()
            r.applySettings(settings.powerCount, settings.readMode)
        }
    }

    fun reconnect() = viewModelScope.launch { ctx.reader.connect(); ctx.reader.applySettings(settings.powerCount, settings.readMode) }

    private fun onTrigger(pressed: Boolean) {
        when (_screen.value) {
            Screen.COUNT -> if (pressed) startCount() else stopReader()
            Screen.LOCATE -> if (pressed) startLocate() else stopReader()
            Screen.ENCODE -> if (pressed) writeTag()
            else -> Unit
        }
    }

    fun stopReader() {
        readWanted = false
        ctx.reader.stopInventory()
        ctx.reader.stopLocate()
        if (eanSearching) stopEanSearch()
    }

    fun toggleCount() = if (readerBusy.value) stopReader() else startCount()

    /** Set while an operation was requested; cleared by stop, so a quick trigger release never leaves the reader on. */
    @Volatile private var readWanted = false

    private fun startCount() {
        if (_active.value == null) return
        readWanted = true
        viewModelScope.launch {
            ctx.reader.setPower(settings.powerCount)
            if (readWanted) ctx.reader.startInventory()
        }
    }


    // ------------------------------------------------------------------ navigation
    fun go(s: Screen) {
        stopReader()
        if (s == Screen.MENU || s == Screen.COUNTS) { ctx.repo.close(); _active.value = null }
        if (s == Screen.COUNTS) refreshServer()
        _screen.value = s
    }

    /** Tile on the start menu. */
    fun openFromMenu(s: Screen) {
        if (s == Screen.LOCATE) _locate.update { it.copy(mode = LocateMode.EAN, target = "", targetLabel = "", proximity = 0, units = emptyList()) }
        if (s == Screen.ENCODE) _encode.update { it.copy(result = null, ok = null) }
        go(s)
    }

    /** Back arrow / system back: one level up. */
    fun back() = go(
        when (_screen.value) {
            Screen.COUNT -> Screen.COUNTS
            Screen.LOCATE -> if (_active.value != null) Screen.COUNT else Screen.MENU
            else -> Screen.MENU
        }
    )

    fun toast(m: String?) { _message.value = m }

    // ------------------------------------------------------------------ sessions
    fun refreshServer() = viewModelScope.launch {
        val api = ctx.api() ?: run { _serverSessions.value = emptyList(); return@launch }
        runCatching { api.sessions() }
            .onSuccess { _serverSessions.value = it }
            .onFailure { _serverSessions.value = emptyList(); toast("No se pudo conectar al servidor") }
    }

    fun newLocalSession(name: String) = viewModelScope.launch {
        val id = dao.insertSession(LocalSession(name = name.ifBlank { "Conteo " + java.text.SimpleDateFormat("dd/MM HH:mm").format(java.util.Date()) }))
        openSession(id)
    }

    fun openServerSession(s: SessionDto) = viewModelScope.launch {
        val existing = dao.sessionForServer(s.id)
        val id = existing?.id ?: dao.insertSession(
            LocalSession(name = s.name, serverSessionId = s.id, siteId = s.site_id, siteName = s.site, expectedUnits = s.expected_units)
        )
        dao.setExpected(id, s.expected_units)
        openSession(id)
    }

    fun openSession(id: Long) = viewModelScope.launch {
        val s = dao.session(id) ?: return@launch
        ctx.reader.resetSeenTags()   // the sled forgets tags reported in the previous count
        ctx.repo.open(id)
        _active.value = s
        _serverProgress.value = null
        _zone.value = null
        ctx.repo.setZone(null, null)
        _zones.value = emptyList()
        if (s.siteId != null) {
            runCatching { ctx.api()?.sites() }.getOrNull()?.firstOrNull { it.id == s.siteId }?.let { _zones.value = it.zones }
        }
        _screen.value = Screen.COUNT
    }

    fun selectZone(z: ZoneDto?) {
        _zone.value = z
        ctx.repo.setZone(z?.id, z?.code)
    }

    fun deleteSession(id: Long) = viewModelScope.launch { dao.deleteSession(id); dao.clearTags(id) }

    fun clearCount() = viewModelScope.launch { stopReader(); ctx.reader.resetSeenTags(); ctx.repo.clear(); toast("Conteo limpiado") }

    // ------------------------------------------------------------------ export
    fun export(kind: ExportKind, format: ExportFormat, dest: ExportDest, includeNoEan: Boolean) = viewModelScope.launch {
        val s = _active.value ?: return@launch
        try {
            val table = withContext(Dispatchers.IO) {
                when (kind) {
                    ExportKind.EAN_QTY -> Exports.eanQty(dao.qtyByGtin(s.id), includeNoEan)
                    ExportKind.ZONE_EAN_QTY -> Exports.zoneEanQty(dao.qtyByZoneGtin(s.id), includeNoEan)
                    ExportKind.EPC_DETAIL -> Exports.epcDetail(dao.tags(s.id))
                }
            }
            val bytes = withContext(Dispatchers.Default) { Exports.bytes(table, format) }
            val name = Exports.fileName(s.name, kind, format)
            when (dest) {
                ExportDest.DOWNLOADS -> { withContext(Dispatchers.IO) { Downloads.save(ctx, name, format.mime, bytes) }; toast("Guardado en Descargas/InventarioRFID/$name") }
                ExportDest.SMB -> { withContext(Dispatchers.IO) { SmbUploader.upload(settings, name, bytes) }; toast("Enviado a \\\\${settings.smbHost}\\${settings.smbShare}\\$name") }
                ExportDest.SHARE -> Downloads.share(ctx, name, format.mime, bytes)
            }
        } catch (e: Exception) {
            toast("Error al exportar: ${e.message}")
        }
    }

    fun testSmb() = viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { SmbUploader.test(settings) } }
        toast(r.fold({ "Carpeta de red OK" }, { "Carpeta de red: ${it.message}" }))
    }

    // ------------------------------------------------------------------ locate
    fun setLocateTarget(t: String, label: String = t) = _locate.update { it.copy(target = t.trim(), targetLabel = label, proximity = 0, units = emptyList()) }

    fun setLocateMode(m: LocateMode) {
        if (_locate.value.mode == m) return
        stopReader()
        _locate.update { it.copy(mode = m, target = "", targetLabel = "", proximity = 0, units = emptyList()) }
    }

    /** Count screen list: false = grouped by EAN, true = one row per UID (EPC). */
    private val _showUid = MutableStateFlow(false)
    val showUid = _showUid.asStateFlow()
    fun setShowUid(on: Boolean) { _showUid.value = on }

    fun locateFromUid(epc: String) {
        _locate.update { it.copy(mode = LocateMode.UID) }
        setLocateTarget(epc, "UID $epc")
        go(Screen.LOCATE)
    }

    fun locateFromEan(ean: String) {
        _locate.update { it.copy(mode = LocateMode.EAN) }
        setLocateTarget(ean, "EAN $ean")
        go(Screen.LOCATE)
    }

    /** From the EAN unit list: switch to precise search of that exact tag. */
    fun locateUnit(epc: String) {
        stopReader()
        _locate.update { it.copy(mode = LocateMode.UID) }
        setLocateTarget(epc, "UID $epc")
        startLocate()
    }

    fun toggleLocate() = if (readerBusy.value || eanSearching) stopReader() else startLocate()

    /** Starts a search with what was typed/scanned (called by the button, Enter from the scanner, or the trigger). */
    fun searchFor(input: String) {
        if (readerBusy.value || eanSearching) stopReader()
        setLocateTarget(input)
        startLocate()
    }

    private fun startLocate() {
        val ui = _locate.value
        val t = ui.target
        if (ui.mode == LocateMode.UID) {
            if (t.length == 24 && t.all { it.isLetterOrDigit() }) {
                readWanted = true
                viewModelScope.launch {
                    ctx.reader.setPower(settings.powerLocate)
                    if (readWanted) ctx.reader.startLocate(t.uppercase())   // Zebra native locate
                }
            }
            else toast("Ingrese un UID / EPC de 24 caracteres")
        } else {
            val gtin = Sgtin96.normalizeGtin(t)   // adds missing leading zeros
            if (gtin == null) toast("Ingrese un EAN válido") else startEanSearch(gtin)
        }
    }

    // --- Search by EAN: plain inventory with repeated reads, keep only tags whose EPC decodes to that GTIN,
    // and turn each unit's signal (RSSI) into a 0-100 proximity. Works with any GS1 prefix length.
    @Volatile private var eanSearching = false
    private var eanTarget: String? = null
    private val eanSeen = HashMap<String, Pair<Double, Long>>()   // EPC -> (smoothed RSSI, last seen ms)
    private var eanTicker: Job? = null

    private fun rssiToProximity(rssi: Double) = (((rssi + 80.0) / 45.0) * 100).toInt().coerceIn(0, 100)  // -80 dBm -> 0, -35 dBm -> 100

    private fun startEanSearch(gtin14: String) {
        eanTarget = gtin14
        synchronized(eanSeen) { eanSeen.clear() }
        _locate.update { it.copy(proximity = 0, units = emptyList()) }
        eanSearching = true
        readerBusy.value = true
        viewModelScope.launch {
            ctx.reader.setRepeatReads(true)
            ctx.reader.setPower(settings.powerLocate)
            if (eanSearching) ctx.reader.startInventory()
        }
        eanTicker?.cancel()
        eanTicker = viewModelScope.launch {
            while (eanSearching) {
                val now = System.currentTimeMillis()
                val units = synchronized(eanSeen) {
                    eanSeen.entries.removeAll { now - it.value.second > 3000 }   // not heard for 3 s
                    eanSeen.map { (epc, v) -> UnitSignal(epc, v.first.toInt(), rssiToProximity(v.first)) }
                }.sortedByDescending { it.rssi }
                _locate.update { it.copy(units = units, proximity = units.firstOrNull()?.proximity ?: 0) }
                readerBusy.value = true
                delay(250)
            }
        }
    }

    private fun onEanSearchTags(batch: List<TagRead>) {
        val target = eanTarget ?: return
        val now = System.currentTimeMillis()
        synchronized(eanSeen) {
            for (t in batch) {
                val epc = t.epc.uppercase()
                if (Sgtin96.decode(epc)?.gtin14 != target) continue
                val r = (t.rssi ?: -80).toDouble()
                val prev = eanSeen[epc]?.first
                eanSeen[epc] = (if (prev == null) r else prev * 0.6 + r * 0.4) to now   // smooth jumps
            }
        }
    }

    private fun stopEanSearch() {
        eanSearching = false
        eanTicker?.cancel()
        readerBusy.value = false
        viewModelScope.launch { ctx.reader.setRepeatReads(false) }   // count mode: one report per tag again
    }

    // ------------------------------------------------------------------ encode
    fun setEncodeGtin(g: String) = _encode.update { it.copy(gtin = g.filter { c -> c.isDigit() }, result = null, ok = null) }

    private fun captureForEncode(batch: List<TagRead>) {
        synchronized(encodeBuffer) {
            batch.forEach { t -> val r = t.rssi ?: -100; if (r > (encodeBuffer[t.epc] ?: -999)) encodeBuffer[t.epc] = r }
        }
    }

    private suspend fun captureTags(ms: Long): List<Pair<String, Int>> {
        synchronized(encodeBuffer) { encodeBuffer.clear() }
        ctx.reader.resetSeenTags()   // so a tag already seen (e.g. a retry on the same tag) is reported again
        ctx.reader.setPower(settings.powerEncode)
        capturing = true
        ctx.reader.startInventory()
        delay(ms)
        ctx.reader.stopInventory()
        delay(150)
        capturing = false
        return synchronized(encodeBuffer) { encodeBuffer.entries.map { it.key to it.value }.sortedByDescending { it.second } }
    }

    /** Reads the closest tag, allocates the next SGTIN-96 for the EAN, writes it and verifies. */
    fun writeTag() = viewModelScope.launch {
        if (_encode.value.working) return@launch
        val typed = _encode.value.gtin
        // Codes of 11-13 digits whose leading zeros were stripped are completed with zeros automatically.
        val gtin = Sgtin96.normalizeGtin(typed)
        if (gtin == null) {
            _encode.update { it.copy(result = "Código inválido: $typed\n(el dígito verificador no cuadra ni agregando ceros)", ok = false) }
            return@launch
        }
        val ean = Sgtin96.displayEan(gtin)
        val note = if (ean.length > typed.length) "Se agregaron ${ean.length - typed.length} cero(s): $ean\n" else ""
        _encode.update { it.copy(working = true, result = "${note}Buscando etiqueta…", ok = null) }
        try {
            val seen = captureTags(1200)
            if (seen.isEmpty()) error("No se detectó ninguna etiqueta. Acérquela al lector.")
            if (seen.size > 1 && seen[0].second - seen[1].second < 6)
                error("Hay ${seen.size} etiquetas cerca. Deje solo la etiqueta a grabar cerca del lector o baje la potencia.")
            val current = seen[0].first
            val newEpc = withContext(Dispatchers.IO) {
                ctx.api()?.let { api -> runCatching { api.nextEpcs(EncodeReq(gtin)).epcs.first() }.getOrNull() }
                    ?: Sgtin96.encode(gtin, settings.companyPrefixLength, settings.nextLocalSerials(gtin, 1).first)
            }
            _encode.update { it.copy(result = "${note}Grabando…") }
            ctx.reader.writeEpc(current, newEpc).getOrThrow()
            val check = captureTags(800).map { it.first }
            if (newEpc !in check) error("Se grabó pero no se pudo verificar. Vuelva a leer la etiqueta.")
            _encode.update { it.copy(working = false, ok = true, written = it.written + 1, result = "${note}Grabada ✔  EAN $ean\n$newEpc") }
        } catch (e: Exception) {
            capturing = false
            _encode.update { it.copy(working = false, ok = false, result = note + (e.message ?: "Error al grabar")) }
        }
    }

    // ------------------------------------------------------------------ settings
    fun setSimulator(on: Boolean) = viewModelScope.launch {
        settings.useSimulator = on
        ctx.resetReader()
        bindReader()
    }

    fun applyReaderSettings() = ctx.reader.applySettings(settings.powerCount, settings.readMode)

    val deviceId get() = ctx.deviceId
}
