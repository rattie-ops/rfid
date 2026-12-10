package com.aswgroup.rfidinventory.data

import android.util.Log

/**
 * Uploads unsynced EPCs of server-linked sessions in batches of 500.
 * The backend de-duplicates per session, so re-sending after a timeout never double counts.
 */
class SyncService(private val dao: CountDao, private val api: () -> RfidApi?, private val deviceId: String) {
    /** Returns null on success, or an error message (reads stay queued and are retried later). */
    suspend fun syncOnce(): String? {
        val client = api() ?: return null
        return try {
            while (true) {
                val chunk = dao.pendingUploads(500)
                if (chunk.isEmpty()) break
                chunk.groupBy { it.serverSessionId to it.zoneId }.forEach { (key, rows) ->
                    client.uploadReads(key.first, ReadBatchDto(deviceId, key.second, rows.map { ReadDto(it.epc, it.rssi) }))
                    dao.markSynced(rows.map { it.id })
                }
            }
            null
        } catch (e: retrofit2.HttpException) {
            Log.w("SyncService", "HTTP ${e.code()}", e)
            if (e.code() == 409) "El conteo del servidor ya está cerrado" else "Servidor respondió ${e.code()}"
        } catch (e: Exception) {
            Log.w("SyncService", "sync failed", e)
            "Sin conexión con el servidor"
        }
    }
}
