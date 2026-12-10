package com.aswgroup.rfidinventory.data

import android.util.Log
import com.aswgroup.rfidinventory.reader.Sgtin96
import com.aswgroup.rfidinventory.reader.TagRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Live numbers for the count screen (published at most a few times per second). */
data class LiveCount(
    val unique: Int = 0,
    val totalReads: Int = 0,
    val readsPerSec: Int = 0,
    val withoutEan: Int = 0,
    val byEan: List<Pair<String, Int>> = emptyList(),   // EAN (or GTIN-14) -> units, largest first
    val uids: List<Pair<String, String?>> = emptyList(), // every unique EPC (UID) with its GTIN-14, in read order
)

/**
 * Receives reader batches, keeps the unique EPC set in memory (O(1) per read), and writes only NEW
 * EPCs to Room through a single writer coroutine, so tens of thousands of tags never block the UI.
 */
class CountRepository(private val dao: CountDao) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seen = ConcurrentHashMap.newKeySet<String>()
    private val byEan = ConcurrentHashMap<String, AtomicInteger>()
    private val withoutEan = AtomicInteger(0)
    private val total = AtomicInteger(0)
    private val order = ArrayList<Pair<String, String?>>()   // EPC -> GTIN-14, in the order first read
    private val writes = Channel<List<TagRow>>(Channel.UNLIMITED)

    @Volatile var sessionId: Long? = null; private set
    @Volatile private var zoneId: Int? = null
    @Volatile private var zoneCode: String? = null

    private val _live = MutableStateFlow(LiveCount())
    val live: StateFlow<LiveCount> = _live.asStateFlow()
    private var lastTotal = 0
    private var lastTick = System.currentTimeMillis()

    init {
        scope.launch {
            for (rows in writes) runCatching { dao.insertTags(rows) }.onFailure { Log.e("CountRepository", "insert", it) }
        }
    }

    /** Loads an existing session's EPCs so a resumed count continues where it stopped. */
    suspend fun open(id: Long) {
        sessionId = id
        seen.clear(); byEan.clear(); withoutEan.set(0); total.set(0); lastTotal = 0
        val rows = dao.tags(id)
        synchronized(order) { order.clear(); rows.forEach { order.add(it.epc to it.gtin) } }
        rows.forEach { addGtin(it.gtin); seen.add(it.epc) }
        publish(force = true)
    }

    fun close() { sessionId = null }

    fun setZone(id: Int?, code: String?) { zoneId = id; zoneCode = code }

    fun onTags(batch: List<TagRead>) {
        val sid = sessionId ?: return
        total.addAndGet(batch.size)
        val fresh = ArrayList<TagRow>()
        for (t in batch) {
            val epc = t.epc.uppercase()
            if (seen.add(epc)) {
                val gtin = Sgtin96.decode(epc)?.gtin14
                addGtin(gtin)
                synchronized(order) { order.add(epc to gtin) }
                fresh += TagRow(sessionId = sid, epc = epc, gtin = gtin, zoneId = zoneId, zoneCode = zoneCode, rssi = t.rssi)
            }
        }
        if (fresh.isNotEmpty()) writes.trySend(fresh)
    }

    private fun addGtin(gtin: String?) {
        if (gtin == null) withoutEan.incrementAndGet()
        else byEan.getOrPut(if (gtin.startsWith("0")) gtin.substring(1) else gtin) { AtomicInteger() }.incrementAndGet()
    }

    /** Called by the UI ticker (~4x/s). */
    fun publish(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val t = total.get()
        val dt = (now - lastTick).coerceAtLeast(1)
        val rate = if (dt >= 1000 || force) ((t - lastTotal) * 1000 / dt).toInt().also { lastTotal = t; lastTick = now } else _live.value.readsPerSec
        val uids = synchronized(order) {
            if (order.size == _live.value.uids.size && !force) _live.value.uids else ArrayList(order)
        }
        _live.value = LiveCount(
            uids = uids,
            unique = seen.size,
            totalReads = t,
            readsPerSec = rate,
            withoutEan = withoutEan.get(),
            byEan = byEan.entries.map { it.key to it.value.get() }.sortedByDescending { it.second }.take(300),
        )
    }

    /** Units read per GTIN-14, all of them (the [live] list keeps only the top 300). */
    fun countsByGtin14(): Map<String, Int> =
        byEan.entries.associate { it.key.padStart(14, '0') to it.value.get() }

    fun withoutEanCount(): Int = withoutEan.get()

    suspend fun clear() {
        val sid = sessionId ?: return
        sessionId = null              // stop accepting reads while clearing
        kotlinx.coroutines.delay(400) // let queued inserts finish so they are deleted too
        dao.clearTags(sid)
        open(sid)
    }
}
