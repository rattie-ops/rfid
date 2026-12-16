package com.aswgroup.rfidinventory.reader

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

data class TagRead(val epc: String, val rssi: Int?)

sealed class ReaderStatus {
    data object Disconnected : ReaderStatus()
    data object Connecting : ReaderStatus()
    /** The sled stopped answering (e.g. the TC screen went off) and the app is connecting it again. */
    data object Reconnecting : ReaderStatus()
    data class Connected(val name: String, val battery: Int? = null) : ReaderStatus()
    data class Error(val message: String) : ReaderStatus()
}

/** How tags answer repeated inventory rounds. */
enum class ReadMode(val label: String) {
    /** Session S0: every tag answers every round. Always re-reads tags already read (default). */
    REREAD_ALL("Normal – siempre relee todo (S0)"),
    /**
     * Session S1 alternating targets A/B: tags that just answered are skipped one round, then read again in the
     * other target, so dense areas read faster but tags never get "stuck" as already read.
     */
    FAST_COUNT("Áreas densas (S1 A/B)"),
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

    /**
     * Called when the app comes back to the screen (screen on, back from another app): checks that the sled
     * really answers. If not, reconnects; if yes, re-arms the trigger events (the sled can lose them asleep).
     */
    suspend fun ensureAlive() {}
    fun applySettings(powerDbm: Int, mode: ReadMode)

    /** Sets transmit power (dBm) before an operation; returns when applied. */
    suspend fun setPower(dbm: Int)

    /**
     * Unique Tag Report is ON during a count (the sled reports each tag only once). Call this when a count
     * starts or is cleared, so the sled forgets the tags of the previous count.
     */
    suspend fun resetSeenTags()

    /** true = report every read of every tag (needed to follow signal strength when searching by EAN). */
    suspend fun setRepeatReads(on: Boolean)

    fun startInventory()
    fun stopInventory()

    /** [mask] (hex, same length as [epc]) limits which bits must match, e.g. any unit of one EAN. */
    fun startLocate(epc: String, mask: String? = null)
    fun stopLocate()

    /** Overwrites the EPC of the tag currently answering with [currentEpc]. */
    suspend fun writeEpc(currentEpc: String, newEpc: String): Result<Unit>
}
