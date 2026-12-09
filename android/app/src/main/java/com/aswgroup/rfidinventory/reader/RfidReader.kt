package com.aswgroup.rfidinventory.reader

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

data class TagRead(val epc: String, val rssi: Int?)

sealed class ReaderStatus {
    data object Disconnected : ReaderStatus()
    data object Connecting : ReaderStatus()
    data class Connected(val name: String, val battery: Int? = null) : ReaderStatus()
    data class Error(val message: String) : ReaderStatus()
}

/** How tags answer repeated inventory rounds. */
enum class ReadMode(val label: String) {
    /** Session S1: each tag answers once, then stays quiet a few seconds. Fastest for full counts. */
    FAST_COUNT("Conteo rápido (S1)"),
    /** Session S0: every tag answers every round. Use to re-read tags that were just read. */
    REREAD_ALL("Releer todo (S0)"),
}

/**
 * Hardware abstraction. The app never calls the Zebra SDK directly, so the simulator
 * (or another brand) can be swapped in.
 */
interface RfidReader {
    val status: StateFlow<ReaderStatus>
    val busy: StateFlow<Boolean>                  // inventory or locate running
    val tags: SharedFlow<List<TagRead>>           // batches of reads, duplicates included
    val trigger: SharedFlow<Boolean>              // sled trigger: true = pressed, false = released
    val proximity: SharedFlow<Int>                // 0..100 while locating a tag

    suspend fun connect()
    suspend fun disconnect()
    fun applySettings(powerDbm: Int, mode: ReadMode)

    fun startInventory()
    fun stopInventory()

    /** [mask] (hex, same length as [epc]) limits which bits must match, e.g. any unit of one EAN. */
    fun startLocate(epc: String, mask: String? = null)
    fun stopLocate()

    /** Overwrites the EPC of the tag currently answering with [currentEpc]. */
    suspend fun writeEpc(currentEpc: String, newEpc: String): Result<Unit>
}
