package com.aswgroup.rfidinventory.ui

import com.aswgroup.rfidinventory.data.DeviceType
import com.aswgroup.rfidinventory.scan.cleanScan

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aswgroup.rfidinventory.RfidApp
import com.aswgroup.rfidinventory.data.CountSyncReq
import com.aswgroup.rfidinventory.data.EncodeReq
import com.aswgroup.rfidinventory.data.SiteDto
import com.aswgroup.rfidinventory.data.LocalSession
import com.aswgroup.rfidinventory.data.SessionDto
import com.aswgroup.rfidinventory.data.SessionSummary
import com.aswgroup.rfidinventory.data.ZoneDto
import com.aswgroup.rfidinventory.export.Downloads
import com.aswgroup.rfidinventory.export.ExportDest
import com.aswgroup.rfidinventory.export.ExportKind
import com.aswgroup.rfidinventory.export.Exports
import com.aswgroup.rfidinventory.export.SmbUploader
import com.aswgroup.rfidinventory.inventory.ExpectedItem
import com.aswgroup.rfidinventory.inventory.InventoryMath
import com.aswgroup.rfidinventory.inventory.InventorySnapshot
import com.aswgroup.rfidinventory.print.LabelPrintJob
import com.aswgroup.rfidinventory.print.LpnClient
import com.aswgroup.rfidinventory.print.NetworkPrinterPort
import com.aswgroup.rfidinventory.print.PriceItem
import com.aswgroup.rfidinventory.print.PrintHistoryEntry
import com.aswgroup.rfidinventory.print.PrintSetup
import com.aswgroup.rfidinventory.print.PrinterUtils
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

/** COUNTS/COUNT = "Identificar RFID"; INVENTORY = "Conteo Inventario" (by category vs the store's expected stock). */
enum class Screen { MENU, COUNTS, COUNT, INVENTORY, LOCATE, ENCODE, RECEIVE, PRINT, SETTINGS, AUDIT }

/** Auditar LPN WMS: articles of one LPN from Oracle WMS, filled with the RFID reads. */
data class AuditUi(
    val lpn: String = "",
    val loading: Boolean = false,
    val loadedLpn: String = "",
    val lines: List<com.aswgroup.rfidinventory.wms.AuditLine> = emptyList(),
    val notInLpn: Map<String, Int> = emptyMap(),
    val withoutEan: Int = 0,
    val error: String? = null,
) {
    val expected: Int get() = lines.sumOf { it.qty }
    val read: Int get() = lines.sumOf { minOf(it.read, it.qty) }
    val complete: Boolean get() = lines.isNotEmpty() && lines.all { it.done }
}

data class EncodeUi(
    val gtin: String = "",
    val working: Boolean = false,
    val result: String? = null,
    val ok: Boolean? = null,
    val written: Int = 0,
    val confirm: EncodeConfirm? = null,   // the tag in front already has an EPC: ask before overwriting it
)

/** Question shown before overwriting a tag that already has a valid SGTIN-96. */
data class EncodeConfirm(val text: String, val currentEpc: String, val gtin: String, val note: String)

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

/** Conteo Inventario screen state. */
data class InventoryUi(
    val storeId: Int = -1,
    val storeName: String = "",
    val loaded: Boolean = false,          // expected inventory downloaded and count open
    val syncing: Boolean = false,
    val finishing: Boolean = false,
    val countName: String = "",
    val source: String = "",
    val syncedAt: Long = 0,
    val snapshot: InventorySnapshot = InventorySnapshot(),
    val message: String? = null,
    val ok: Boolean? = null,
)

/** Imprimir Etiquetas screen state. */
data class PrintUi(
    val lpn: String = "",
    val loading: Boolean = false,
    val items: List<PriceItem> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val qty: Map<Int, Int> = emptyMap(),          // labels to print per item (<= qty from SAP)
    val printing: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val progress: String = "",
    val result: String? = null,
    val ok: Boolean? = null,
    val history: List<PrintHistoryEntry> = emptyList(),
    val printOnScan: Boolean = false,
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
                        _screen.value == Screen.COUNT || _screen.value == Screen.INVENTORY -> ctx.repo.onTags(batch)
                        _screen.value == Screen.LOCATE && eanSearching -> onEanSearchTags(batch)
                        _screen.value == Screen.AUDIT -> onAuditTags(batch)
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

    /** Screen on / back to the app: the RFD40 may have dropped the link while the TC slept. */
    fun onAppResumed() = viewModelScope.launch { ctx.reader.ensureAlive() }

    fun reconnect() = viewModelScope.launch { ctx.reader.connect(); ctx.reader.applySettings(settings.powerCount, settings.readMode) }

    private fun onTrigger(pressed: Boolean) {
        when (_screen.value) {
            Screen.COUNT, Screen.INVENTORY -> if (pressed) startCount() else stopReader()
            Screen.LOCATE -> if (pressed) startLocate() else stopReader()
            Screen.ENCODE -> if (pressed) writeTag()
            Screen.AUDIT -> if (pressed) startAudit() else stopReader()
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


    // ------------------------------------------------------------------ Auditar LPN WMS
    private val _audit = MutableStateFlow(AuditUi())
    val audit = _audit.asStateFlow()
    private var auditCounter = com.aswgroup.rfidinventory.wms.AuditCounter(emptyList())

    private fun wms() = com.aswgroup.rfidinventory.wms.WmsClient(settings.wmsUrl, settings.wmsUser, settings.wmsPassword)

    fun setAuditLpn(t: String) = _audit.update { it.copy(lpn = t.trim()) }

    /** Scanner Enter / BUSCAR: brings the LPN articles (EAN, ITEM, QTY) from Oracle WMS. */
    fun fetchAudit(raw: String = _audit.value.lpn) {
        val lpn = raw.trim()
        if (lpn.isEmpty() || _audit.value.loading) return
        stopReader()
        _audit.update { AuditUi(lpn = lpn, loading = true) }
        viewModelScope.launch {
            ctx.reader.resetSeenTags()   // the sled reports again tags seen in the previous LPN
            val r = withContext(Dispatchers.IO) { runCatching { wms().lpnLines(lpn) } }
            r.onSuccess { lines ->
                auditCounter = com.aswgroup.rfidinventory.wms.AuditCounter(lines)
                _audit.update {
                    it.copy(loading = false, loadedLpn = lpn, lines = lines,
                        error = if (lines.isEmpty()) "LPN no encontrado en el WMS: $lpn no tiene inventario. Revise el código." else null)
                }
            }.onFailure { e ->
                _audit.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun toggleAuditRead() = if (readerBusy.value) stopReader() else startAudit()

    private fun startAudit() {
        if (_audit.value.lines.isEmpty() || _audit.value.loading) return
        readWanted = true
        viewModelScope.launch {
            ctx.reader.setPower(settings.powerAudit)
            if (readWanted) ctx.reader.startInventory()
        }
    }

    private fun onAuditTags(batch: List<TagRead>) {
        val changed = synchronized(auditCounter) { auditCounter.add(batch.map { it.epc }) }
        if (!changed) return
        _audit.update { a ->
            synchronized(auditCounter) {
                a.copy(lines = auditCounter.apply(a.lines), notInLpn = LinkedHashMap(auditCounter.notInLpn), withoutEan = auditCounter.withoutEan)
            }
        }
    }

    /** Volver a leer / Limpiar: same LPN, counts from zero. */
    fun auditAgain() = viewModelScope.launch {
        stopReader()
        ctx.reader.resetSeenTags()
        synchronized(auditCounter) { auditCounter.clear() }
        _audit.update { a -> a.copy(lines = a.lines.map { it.copy(read = 0) }, notInLpn = emptyMap(), withoutEan = 0) }
    }

    /** Siguiente LPN: empty screen, ready for the scanner. */
    fun nextAudit() {
        stopReader()
        auditCounter = com.aswgroup.rfidinventory.wms.AuditCounter(emptyList())
        _audit.value = AuditUi()
    }

    /** Configuración → Probar conexión (Oracle WMS). */
    fun testWms() = viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { wms().test() } }
        toast(r.fold({ "Oracle WMS: conexión correcta" }, { "Oracle WMS: ${it.message ?: it.javaClass.simpleName}" }))
    }

    // ------------------------------------------------------------------ barcode scanner (DataWedge Intent)
    /** A barcode from the scanner: goes to the screen in front and searches at once. */
    /** Every barcode scan goes through here: optional rule "remove all leading zeros" (Configuración → Escáner). */
    fun onBarcode(raw: String) {
        val code = cleanScan(raw, settings.scanStripZeros)
        if (code.isEmpty()) return
        when (_screen.value) {
            Screen.LOCATE -> searchFor(code)
            Screen.ENCODE -> setEncodeGtin(code)
            Screen.PRINT -> fetchLpn(code)
            Screen.AUDIT -> fetchAudit(code)
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ device type (Bodega / Tienda)
    val deviceType = MutableStateFlow(settings.deviceType)

    fun setDeviceType(t: DeviceType) {
        if (settings.deviceType == t) return
        settings.deviceType = t
        deviceType.value = t
        toast("Equipo cambiado a ${t.label}")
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
        if (s == Screen.ENCODE) _encode.update { it.copy(result = null, ok = null, confirm = null) }
        if (s == Screen.PRINT) _print.update { it.copy(printOnScan = settings.printOnScan) }
        go(s)
        if (s == Screen.INVENTORY) openInventory()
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
        val id = dao.insertSession(LocalSession(name = name.trim().ifBlank { Exports.autoSessionName() }))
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
    /** Exportar: CSV with the content and destination chosen in Configuración, no questions asked. */
    fun export() = viewModelScope.launch {
        val s = _active.value ?: return@launch
        val kind = settings.exportKind
        val dest = settings.exportDest
        val noEan = settings.exportIncludeNoEan
        if (dest == ExportDest.SMB && !settings.smbEnabled) {
            toast("Carpeta de red no configurada. Complete los datos en Configuración → Carpeta de red.")
            return@launch
        }
        try {
            val table = withContext(Dispatchers.IO) {
                when (kind) {
                    ExportKind.EAN -> Exports.eanQty(dao.qtyByGtin(s.id), noEan)
                    ExportKind.EAN_DETAIL -> Exports.eanDetail(dao.tags(s.id), noEan)
                }
            }
            val bytes = withContext(Dispatchers.Default) { Exports.csv(table) }
            val name = Exports.fileName(s.name, kind)
            when (dest) {
                ExportDest.DOWNLOADS -> { withContext(Dispatchers.IO) { Downloads.save(ctx, name, "text/csv", bytes) }; toast("✓ Guardado en Descargas/InventarioRFID/$name") }
                ExportDest.SMB -> { withContext(Dispatchers.IO) { SmbUploader.upload(settings, name, bytes) }; toast("✓ Enviado a \\\\${settings.smbHost}\\${settings.smbShare}\\$name") }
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

    /**
     * Reads the closest tag. A blank tag (or one without EAN) is written at once with the next SGTIN-96;
     * a tag that already has a valid EPC first asks, so serials are not wasted and factory tags are not erased by mistake.
     */
    fun writeTag() = viewModelScope.launch {
        if (_encode.value.working || _encode.value.confirm != null) return@launch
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
            val old = Sgtin96.decode(current)
            if (old != null) {
                val text = if (old.gtin14 == gtin)
                    "Esta etiqueta ya está grabada con este EAN (serial ${old.serial}).\n\n¿Regrabar con un serial nuevo?"
                else
                    "Esta etiqueta es de otro artículo (EAN ${old.ean}).\n\n¿Sobrescribirla con el EAN $ean?"
                _encode.update { it.copy(working = false, result = "${note}Etiqueta con EPC: $current", confirm = EncodeConfirm(text, current, gtin, note)) }
                return@launch
            }
            writeEncode(current, gtin, note)
        } catch (e: Exception) {
            capturing = false
            _encode.update { it.copy(working = false, ok = false, result = note + (e.message ?: "Error al grabar")) }
        }
    }

    /** Answer to the question of writeTag: No leaves the tag as it is; Sí writes a new serial. */
    fun answerEncode(yes: Boolean) = viewModelScope.launch {
        val c = _encode.value.confirm ?: return@launch
        if (!yes) {
            _encode.update { it.copy(confirm = null, ok = null, result = "No se grabó. La etiqueta queda como estaba.") }
            return@launch
        }
        _encode.update { it.copy(confirm = null, working = true, result = "${c.note}Grabando…", ok = null) }
        try {
            writeEncode(c.currentEpc, c.gtin, c.note)
        } catch (e: Exception) {
            capturing = false
            _encode.update { it.copy(working = false, ok = false, result = c.note + (e.message ?: "Error al grabar")) }
        }
    }

    /** Allocates the next serial for the GTIN, writes it over [current] and checks it reading the tag again. */
    private suspend fun writeEncode(current: String, gtin: String, note: String) {
        val ean = Sgtin96.displayEan(gtin)
        val newEpc = withContext(Dispatchers.IO) {
            ctx.api()?.let { api -> runCatching { api.nextEpcs(EncodeReq(gtin)).epcs.first() }.getOrNull() }
                ?: Sgtin96.encode(gtin, settings.companyPrefixLength, settings.nextLocalSerials(gtin, 1).first)
        }
        _encode.update { it.copy(result = "${note}Grabando…") }
        ctx.reader.writeEpc(current, newEpc).getOrThrow()
        val check = captureTags(800).map { it.first }
        if (newEpc !in check) error("Se grabó pero no se pudo verificar. Vuelva a leer la etiqueta.")
        _encode.update { it.copy(working = false, ok = true, written = it.written + 1, result = "${note}Grabada ✔  EAN $ean\n$newEpc") }
    }

    // ------------------------------------------------------------------ store (Configuración)
    private val _sites = MutableStateFlow<List<SiteDto>>(emptyList())
    val sites = _sites.asStateFlow()
    private val _sitesLoading = MutableStateFlow(false)
    val sitesLoading = _sitesLoading.asStateFlow()

    fun loadSites() = viewModelScope.launch {
        val api = ctx.api() ?: run { toast("Configure primero la URL del servidor"); return@launch }
        _sitesLoading.value = true
        runCatching { api.sites() }
            .onSuccess { list -> _sites.value = list.sortedWith(compareBy<SiteDto>({ it.type != "store" }, { it.country.orEmpty() }, { it.name })) }
            .onFailure { toast("No se pudo leer la lista de tiendas del servidor") }
        _sitesLoading.value = false
    }

    fun chooseStore(site: SiteDto) {
        if (settings.storeId != site.id) settings.inventorySession = -1L   // a count in progress belongs to the old store
        settings.storeId = site.id
        settings.storeName = site.name
        toast("Tienda: ${site.name}")
    }

    // ------------------------------------------------------------------ Conteo Inventario
    private val _inventory = MutableStateFlow(InventoryUi())
    val inventory = _inventory.asStateFlow()
    @Volatile private var invExpected: List<ExpectedItem> = emptyList()

    init {
        // Fills the category progress while reading (4x per second, only on this screen).
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                if (_screen.value == Screen.INVENTORY && _inventory.value.loaded) {
                    val snap = InventoryMath.progress(invExpected, ctx.repo.countsByGtin14(), ctx.repo.withoutEanCount())
                    _inventory.update { it.copy(snapshot = snap) }
                }
                delay(250)
            }
        }
    }

    private fun expectedFile(localId: Long) = java.io.File(ctx.filesDir, "inventory_$localId.tsv")

    /** Opening the screen resumes the count in progress of this store (reads and expected stay on the device). */
    private fun openInventory() {
        _inventory.value = InventoryUi(storeId = settings.storeId, storeName = settings.storeName)
        val id = settings.inventorySession
        if (id <= 0 || settings.storeId < 0) return
        viewModelScope.launch {
            val s = dao.session(id)
            val f = expectedFile(id)
            if (s == null || s.siteId != settings.storeId || !f.exists()) { settings.inventorySession = -1L; return@launch }
            val items = withContext(Dispatchers.IO) { InventoryMath.decode(f.readText()) }
            activateInventory(s, items)
            _inventory.update { it.copy(message = "Conteo en curso retomado. Presione Sync para actualizar el esperado.", ok = null) }
        }
    }

    private suspend fun activateInventory(s: LocalSession, items: List<ExpectedItem>) {
        ctx.reader.resetSeenTags()
        ctx.repo.open(s.id)
        ctx.repo.setZone(null, null)
        _zone.value = null
        _zones.value = emptyList()
        _active.value = s
        _serverProgress.value = null
        invExpected = items
        val snap = InventoryMath.progress(items, ctx.repo.countsByGtin14(), ctx.repo.withoutEanCount())
        _inventory.update { it.copy(loaded = true, countName = s.name, snapshot = snap) }
    }

    /** "Sync inventory" (top right): uploads pending reads, then downloads the store's expected stock by EAN/category. */
    fun syncInventory() = viewModelScope.launch {
        if (_inventory.value.syncing || _inventory.value.finishing) return@launch
        val api = ctx.api() ?: run { _inventory.update { it.copy(message = "Configure el servidor en Configuración.", ok = false) }; return@launch }
        val storeId = settings.storeId
        if (storeId < 0) { _inventory.update { it.copy(message = "Elija la tienda en Configuración.", ok = false) }; return@launch }
        stopReader()
        _inventory.update { it.copy(syncing = true, message = "Sincronizando inventario…", ok = null) }
        delay(500)   // let the last reads reach the local database before the count is reloaded
        try {
            ctx.sync.syncOnce()
            val res = api.syncCount(storeId, CountSyncReq(ctx.deviceId))
            val items = res.items.mapNotNull { d ->
                Sgtin96.normalizeGtin(d.gtin)?.let { g -> ExpectedItem(g, d.qty, d.category ?: InventoryMath.NO_CATEGORY, d.description) }
            }
            val existing = dao.sessionForServer(res.session.id)
            val id = existing?.id ?: dao.insertSession(
                LocalSession(name = res.session.name, serverSessionId = res.session.id, siteId = storeId,
                    siteName = settings.storeName, expectedUnits = items.sumOf { it.qty })
            )
            dao.setExpected(id, items.sumOf { it.qty })
            withContext(Dispatchers.IO) { expectedFile(id).writeText(InventoryMath.encode(items)) }
            settings.inventorySession = id
            activateInventory(dao.session(id)!!, items)
            val from = when (res.source) { "retail_pro" -> "Retail Pro"; "oracle_wms" -> "Oracle WMS"; "stock" -> "inventario cargado en la web"; else -> "el conteo del servidor" }
            _inventory.update {
                it.copy(syncing = false, source = res.source, syncedAt = System.currentTimeMillis(), ok = items.isNotEmpty(),
                    message = if (items.isEmpty()) "La tienda no tiene inventario esperado. Cárguelo en la web (Sites → Importar inventario)."
                    else "Inventario sincronizado desde $from: ${items.sumOf { i -> i.qty }} piezas en ${items.size} EAN.")
            }
        } catch (e: retrofit2.HttpException) {
            val detail = runCatching { e.response()?.errorBody()?.string() }.getOrNull()?.take(200).orEmpty()
            _inventory.update { it.copy(syncing = false, ok = false, message = "El servidor respondió ${e.code()}. $detail".trim()) }
        } catch (e: Exception) {
            _inventory.update { it.copy(syncing = false, ok = false, message = "Sin conexión con el servidor (${e.message ?: e.javaClass.simpleName})") }
        }
    }

    fun toggleInventoryRead() = if (readerBusy.value) stopReader() else if (_inventory.value.loaded) startCount() else Unit

    /** Uploads every read and closes the count on the server (it appears in the web's Historial de conteos). */
    fun finishInventory() = viewModelScope.launch {
        val s = _active.value ?: return@launch
        val sid = s.serverSessionId ?: return@launch
        val api = ctx.api() ?: run { _inventory.update { it.copy(message = "Sin servidor configurado", ok = false) }; return@launch }
        stopReader()
        _inventory.update { it.copy(finishing = true, message = "Subiendo lecturas…", ok = null) }
        delay(700)   // let the last reads reach the local database
        val err = ctx.sync.syncOnce()
        if (err != null) { _inventory.update { it.copy(finishing = false, ok = false, message = "No se pudo subir: $err. Las lecturas quedan guardadas; intente de nuevo.") }; return@launch }
        try {
            val r = api.closeSession(sid)
            val acc = r.get("accuracy_pct")?.takeIf { !it.isJsonNull }?.asDouble
            val counted = r.get("counted")?.takeIf { !it.isJsonNull }?.asInt
            val expected = r.get("expected")?.takeIf { !it.isJsonNull }?.asInt
            settings.inventorySession = -1L
            withContext(Dispatchers.IO) { expectedFile(s.id).delete() }
            ctx.repo.close()
            _active.value = null
            invExpected = emptyList()
            _inventory.value = InventoryUi(
                storeId = settings.storeId, storeName = settings.storeName, ok = true,
                message = "Conteo enviado: ${counted ?: "-"} de ${expected ?: "-"} piezas" + (acc?.let { " · exactitud ${"%.1f".format(it)}%" } ?: "") +
                    ". Ya aparece en la web → Historial de conteos.",
            )
        } catch (e: retrofit2.HttpException) {
            _inventory.update { it.copy(finishing = false, ok = false, message = "El servidor respondió ${e.code()} al cerrar el conteo.") }
        } catch (e: Exception) {
            _inventory.update { it.copy(finishing = false, ok = false, message = "Sin conexión con el servidor. Las lecturas quedan guardadas.") }
        }
    }

    // ------------------------------------------------------------------ print labels
    private val _print = MutableStateFlow(PrintUi())
    val print = _print.asStateFlow()
    @Volatile private var printCancel = false

    fun setPrintLpn(t: String) = _print.update { it.copy(lpn = t.trim()) }

    fun setPrintOnScan(on: Boolean) { settings.printOnScan = on; _print.update { it.copy(printOnScan = on) } }

    /** Scanner Enter / BUSCAR button: brings the LPN from SAP; prints at once when "imprimir al escanear" is on. */
    fun fetchLpn(raw: String = _print.value.lpn) {
        val lpn = raw.trim()
        if (lpn.isEmpty() || _print.value.loading || _print.value.printing) return
        val auto = settings.printOnScan
        _print.update { it.copy(lpn = lpn, loading = true, items = emptyList(), selected = emptySet(), qty = emptyMap(), result = null, ok = null) }
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { LpnClient(settings.lpnUrl, settings.lpnUser, settings.lpnPassword).fetch(lpn) }
            }
            r.onFailure { e ->
                _print.update { it.copy(loading = false, result = "No se pudo consultar el LPN: ${e.message ?: e.javaClass.simpleName}", ok = false) }
            }
            r.onSuccess { list ->
                _print.update {
                    it.copy(
                        loading = false, items = list, selected = list.indices.toSet(),
                        qty = list.indices.associateWith { i -> list[i].qty },
                        result = if (list.isEmpty()) "No se encontró información para el LPN $lpn" else null,
                        ok = if (list.isEmpty()) false else null,
                    )
                }
                if (auto && list.isNotEmpty()) printSelected()
            }
        }
    }

    fun togglePrintItem(i: Int) = _print.update { it.copy(selected = if (i in it.selected) it.selected - i else it.selected + i) }

    fun selectAllPrint(all: Boolean) = _print.update { it.copy(selected = if (all) it.items.indices.toSet() else emptySet()) }

    fun setPrintQty(i: Int, q: Int) = _print.update {
        val max = it.items.getOrNull(i)?.qty ?: 0
        it.copy(qty = it.qty + (i to q.coerceIn(0, max)))
    }

    fun clearPrint() { if (!_print.value.printing) _print.update { PrintUi(history = it.history, printOnScan = it.printOnScan) } }

    fun cancelPrint() { printCancel = true }

    /** Prints the selected articles with the edited quantities. */
    fun printSelected() {
        val ui = _print.value
        if (ui.printing) return
        val list = ui.selected.sorted().mapNotNull { i ->
            val item = ui.items.getOrNull(i) ?: return@mapNotNull null
            val q = ui.qty[i] ?: item.qty
            if (q > 0) item.copy(qty = q) else null
        }
        LabelPrintJob.validate(list)?.let { why -> _print.update { it.copy(result = why, ok = false) }; return }
        val lpn = ui.lpn
        val auto = settings.printOnScan
        printCancel = false
        _print.update { it.copy(printing = true, done = 0, total = list.sumOf { i -> i.qty }, progress = "Preparando…", result = null, ok = null) }
        viewModelScope.launch {
            try {
                val setup = PrintSetup(
                    normal = settings.printerConfig(rfid = false),
                    rfid = settings.printerConfig(rfid = true),
                    autoCalibrateRfid = settings.autoCalibrateRfid,
                )
                val epcs = withContext(Dispatchers.IO) { allocatePrintEpcs(list) }
                val result = withContext(Dispatchers.IO) {
                    LabelPrintJob(
                        lpn, list, setup, NetworkPrinterPort, { i -> epcs[i].orEmpty() },
                        onProgress = { d, t, txt -> _print.update { it.copy(done = d, total = t, progress = txt) } },
                        cancelled = { printCancel },
                    ).run()
                }
                // Log file per LPN in Descargas/InventarioRFID (same information as the old app's log).
                val logName = "Impresion_${lpn.filter { it.isLetterOrDigit() }.ifEmpty { "LPN" }}_" +
                    java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".txt"
                val saved = withContext(Dispatchers.IO) {
                    runCatching { Downloads.save(ctx, logName, "text/plain", LabelPrintJob.logText(result).toByteArray()) }.isSuccess
                }
                _print.update {
                    val base = it.copy(
                        printing = false, progress = "", ok = result.ok,
                        result = result.message + if (saved) "\nRegistro: Descargas/InventarioRFID/$logName" else "",
                        history = (result.entries.asReversed() + it.history).take(150),
                    )
                    // Scanner mode: leave the screen ready for the next LPN.
                    if (auto && result.ok) base.copy(lpn = "", items = emptyList(), selected = emptySet(), qty = emptyMap()) else base
                }
            } catch (e: Exception) {
                _print.update { it.copy(printing = false, progress = "", ok = false, result = "Error al imprimir: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    /**
     * EPCs for the RFID articles: from the server when configured (central serials, never repeated),
     * otherwise random 38-bit serials like the old app.
     */
    private suspend fun allocatePrintEpcs(items: List<PriceItem>): Map<Int, List<String>> {
        val used = HashSet<Long>()
        val api = ctx.api()
        return items.withIndex().filter { it.value.needsRfidLabel && it.value.qty > 0 }.associate { (i, item) ->
            val gtin = requireNotNull(Sgtin96.normalizeGtin(item.ean.orEmpty())) { "EAN inválido: ${item.ean}" }
            val fromServer = api?.let { a ->
                runCatching { a.nextEpcs(EncodeReq(gtin, item.qty)).epcs }.getOrNull()
                    ?.takeIf { l -> l.size == item.qty && l.all { e -> Sgtin96.decode(e)?.gtin14 == gtin } }
            }
            i to (fromServer ?: LabelPrintJob.randomEpcs(gtin, settings.companyPrefixLength, item.qty, used))
        }
    }

    /** Configuración: checks that the printer answers on port 9100. */
    fun testPrinter(rfid: Boolean) = viewModelScope.launch {
        val ip = settings.printerConfig(rfid).ip
        val name = if (rfid) "Impresora RFID" else "Impresora normal"
        if (ip.isBlank()) { toast("$name: falta la IP"); return@launch }
        val r = withContext(Dispatchers.IO) { PrinterUtils.sendZplToPrinterDetailed(ip, "~HS") }
        toast(if (r.sent) "$name ($ip): conectada" else "$name: ${r.diagnostic}")
    }

    fun calibrateRfidPrinter() = viewModelScope.launch {
        val ip = settings.printerConfig(rfid = true).ip
        if (ip.isBlank()) { toast("Impresora RFID: falta la IP"); return@launch }
        toast("Calibrando impresora RFID… (avanza algunas etiquetas)")
        val r = withContext(Dispatchers.IO) { PrinterUtils.calibrateRfidTags(ip) }
        toast(if (r.confirmed) "Calibración RFID confirmada" else "Calibración: ${r.error ?: r.diagnostic}")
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
