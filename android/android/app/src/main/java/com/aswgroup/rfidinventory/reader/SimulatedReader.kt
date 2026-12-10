package com.aswgroup.rfidinventory.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Fake reader for testing the app on any phone or emulator without a sled. */
class SimulatedReader : RfidReader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _status = MutableStateFlow<ReaderStatus>(ReaderStatus.Disconnected)
    override val status = _status.asStateFlow()
    private val _busy = MutableStateFlow(false)
    override val busy = _busy.asStateFlow()
    override val tags = MutableSharedFlow<List<TagRead>>(extraBufferCapacity = 64)
    override val trigger = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    override val proximity = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    private var job: Job? = null
    private var power = 30
    private val written = mutableMapOf<String, String>()

    // 19 demo SKU-sizes x 10 units, same GTINs as backend/seed_demo.py, plus 2 non-GS1 tags.
    private val population: MutableList<String> by lazy {
        val l = mutableListOf<String>()
        for (ref in 101..119) {
            val body = "07501234" + ref.toString().padStart(5, '0')
            val gtin = body + Sgtin96.checkDigit(body)
            for (s in 1..10L) l += Sgtin96.encode(gtin, 7, s)
        }
        l += "E28011700000020A1B2C3D4E"
        l += "E28011700000020A1B2C3D4F"
        l
    }

    override suspend fun connect() { _status.value = ReaderStatus.Connected("Simulador", 87) }
    override suspend fun disconnect() { stopInventory(); _status.value = ReaderStatus.Disconnected }
    override fun applySettings(powerDbm: Int, mode: ReadMode) { power = powerDbm }
    override suspend fun setPower(dbm: Int) { power = dbm.coerceIn(5, 30) }

    override fun startInventory() {
        if (_busy.value) return
        _busy.value = true
        job = scope.launch {
            while (isActive) {
                val visible = (population.size * power / 30).coerceIn(1, population.size)
                tags.tryEmit(List(60) { population[Random.nextInt(visible)] }.map { TagRead(written[it] ?: it, -40 - Random.nextInt(35)) })
                delay(100)
            }
        }
    }

    override fun stopInventory() { job?.cancel(); _busy.value = false }

    override suspend fun resetSeenTags() = Unit

    override suspend fun setRepeatReads(on: Boolean) = Unit

    override fun startLocate(epc: String, mask: String?) {
        if (_busy.value) return
        _busy.value = true
        job = scope.launch {
            var d = 10
            while (isActive) {
                d = (d + Random.nextInt(-6, 12)).coerceIn(0, 100)
                proximity.tryEmit(d)
                delay(150)
            }
        }
    }

    override fun stopLocate() = stopInventory()

    override suspend fun writeEpc(currentEpc: String, newEpc: String): Result<Unit> {
        delay(300)
        written[currentEpc] = newEpc
        return Result.success(Unit)
    }
}
