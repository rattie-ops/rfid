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

enum class Screen { HOME, COUNT, LOCATE, ENCODE, SETTINGS }
enum class ExportDest(val label: String) { DOWNLOADS("Guardar en Descargas"), SMB("Carpeta de red"), SHARE("Compartir…") }

data class EncodeUi(
    val gtin: String = "",
    val working: Boolean = false,
    val result: String? = null,
    val ok: Boolean? = null,
    val written: Int = 0,
)

data class LocateUi(
    val target: String = "",          // EAN or EPC typed/selected
    val targetLabel: String = "",
    val proximity: Int = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app as RfidApp
    private val dao = ctx.db.dao()

    private val _screen = MutableStateFlow(Screen.HOME)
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
                    if (capturing) captureForEncode(batch) else if (_screen.value == Screen.COUNT) ctx.repo.onTags(batch)
                }
            },
            viewModelScope.launch { r.proximity.collect { p -> _locate.update { it.copy(proximity = p) } } },
            viewModelScope.launch { r.trigger.collect { pressed -> onTrigger(pressed) } },
        )
        viewModelScope.launch {
            r.connect()
            r.applySettings(settings.powerDbm, settings.readMode)
        }
    }

    fun reconnect() = viewModelScope.launch { ctx.reader.connect(); ctx.reader.applySettings(settings.powerDbm, settings.readMode) }

    private fun onTrigger(pressed: Boolean) {
        when (_screen.value) {
            Screen.COUNT -> if (pressed) startCount() else stopReader()
            Screen.LOCATE -> if (pressed) startLocate() else stopReader()
            Screen.ENCODE -> if (pressed) writeTag()
            else -> Unit
        }
    }

    fun stopReader() {
        ctx.reader.stopInventory()
        ctx.reader.stopLocate()
    }

    fun toggleCount() = if (readerBusy.value) stopReader() else startCount()

    private fun startCount() {
        if (_active.value == null) return
        ctx.reader.startInventory()
    }

    fun setPower(dbm: Int) { settings.powerDbm = dbm; ctx.reader.applySettings(dbm, settings.readMode) }

    // ------------------------------------------------------------------ navigation
    fun go(s: Screen) {
        stopReader()
        if (s == Screen.HOME) { ctx.repo.close(); _active.value = null; refreshServer() }
        _screen.value = s
    }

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
    fun setLocateTarget(t: String, label: String = t) = _locate.update { it.copy(target = t.trim(), targetLabel = label, proximity = 0) }

    /** Count screen list: false = grouped by EAN, true = one row per UID (EPC). */
    private val _showUid = MutableStateFlow(false)
    val showUid = _showUid.asStateFlow()
    fun setShowUid(on: Boolean) { _showUid.value = on }

    fun locateFromUid(epc: String) {
        setLocateTarget(epc, "UID $epc")
        go(Screen.LOCATE)
    }

    fun locateFromEan(ean: String) {
        setLocateTarget(ean, "EAN $ean")
        go(Screen.LOCATE)
    }

    fun toggleLocate() = if (readerBusy.value) stopReader() else startLocate()

    private fun startLocate() {
        val t = _locate.value.target
        when {
            t.length == 24 && t.all { it.isLetterOrDigit() } -> ctx.reader.startLocate(t.uppercase())
            // Any unit of this EAN: EPC with serial 0 + mask that ignores filter and serial.
            Sgtin96.isValidGtin(t) -> ctx.reader.startLocate(Sgtin96.encode(t, settings.companyPrefixLength, 0), Sgtin96.productMask())  // zeros added if missing
            else -> toast("Ingrese un EAN válido o un EPC de 24 caracteres")
        }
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

    fun applyReaderSettings() = ctx.reader.applySettings(settings.powerDbm, settings.readMode)

    val deviceId get() = ctx.deviceId
}
