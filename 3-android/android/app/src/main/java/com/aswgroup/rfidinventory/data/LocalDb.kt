package com.aswgroup.rfidinventory.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** A count on this device. If [serverSessionId] is set, its reads are uploaded to the backend. */
@Entity(tableName = "count_session")
data class LocalSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val serverSessionId: Int? = null,
    val siteId: Int? = null,
    val siteName: String? = null,
    val expectedUnits: Int? = null,
)

/** One row per unique EPC per session. */
@Entity(
    tableName = "tag",
    indices = [Index(value = ["sessionId", "epc"], unique = true), Index(value = ["synced"])],
)
data class TagRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val epc: String,
    val gtin: String?,          // null = not SGTIN-96 (no EAN)
    val zoneId: Int?,
    val zoneCode: String?,
    val rssi: Int?,
    val firstSeen: Long = System.currentTimeMillis(),
    val synced: Boolean = false,
)

data class SessionSummary(
    val id: Long, val name: String, val createdAt: Long, val serverSessionId: Int?, val siteName: String?,
    val expectedUnits: Int?, val tagCount: Int, val unsynced: Int,
)

data class GtinQty(val gtin: String?, val zoneCode: String?, val qty: Int)

data class PendingUpload(val id: Long, val epc: String, val zoneId: Int?, val rssi: Int?, val serverSessionId: Int)

@Dao
interface CountDao {
    @Insert suspend fun insertSession(s: LocalSession): Long

    @Query("SELECT * FROM count_session WHERE id = :id") suspend fun session(id: Long): LocalSession?

    @Query("SELECT * FROM count_session WHERE serverSessionId = :serverId LIMIT 1")
    suspend fun sessionForServer(serverId: Int): LocalSession?

    @Query(
        """SELECT s.id, s.name, s.createdAt, s.serverSessionId, s.siteName, s.expectedUnits,
                  COUNT(t.id) AS tagCount, COALESCE(SUM(CASE WHEN t.synced = 0 THEN 1 ELSE 0 END), 0) AS unsynced
           FROM count_session s LEFT JOIN tag t ON t.sessionId = s.id
           GROUP BY s.id ORDER BY s.createdAt DESC"""
    )
    fun sessions(): Flow<List<SessionSummary>>

    @Query("UPDATE count_session SET expectedUnits = :expected WHERE id = :id")
    suspend fun setExpected(id: Long, expected: Int?)

    @Query("DELETE FROM count_session WHERE id = :id") suspend fun deleteSession(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTags(rows: List<TagRow>)

    @Query("SELECT epc FROM tag WHERE sessionId = :sessionId") suspend fun epcs(sessionId: Long): List<String>

    @Query("SELECT gtin FROM tag WHERE sessionId = :sessionId") suspend fun gtins(sessionId: Long): List<String?>

    @Query("SELECT * FROM tag WHERE sessionId = :sessionId ORDER BY firstSeen") suspend fun tags(sessionId: Long): List<TagRow>

    @Query("SELECT gtin, NULL AS zoneCode, COUNT(*) AS qty FROM tag WHERE sessionId = :sessionId GROUP BY gtin ORDER BY gtin")
    suspend fun qtyByGtin(sessionId: Long): List<GtinQty>

    @Query("SELECT gtin, zoneCode, COUNT(*) AS qty FROM tag WHERE sessionId = :sessionId GROUP BY zoneCode, gtin ORDER BY zoneCode, gtin")
    suspend fun qtyByZoneGtin(sessionId: Long): List<GtinQty>

    @Query("DELETE FROM tag WHERE sessionId = :sessionId") suspend fun clearTags(sessionId: Long)

    @Query(
        """SELECT t.id, t.epc, t.zoneId, t.rssi, s.serverSessionId FROM tag t
           JOIN count_session s ON s.id = t.sessionId
           WHERE t.synced = 0 AND s.serverSessionId IS NOT NULL ORDER BY t.id LIMIT :limit"""
    )
    suspend fun pendingUploads(limit: Int = 500): List<PendingUpload>

    @Query("UPDATE tag SET synced = 1 WHERE id IN (:ids)") suspend fun markSynced(ids: List<Long>)

    @Query(
        """SELECT COUNT(*) FROM tag t JOIN count_session s ON s.id = t.sessionId
           WHERE t.synced = 0 AND s.serverSessionId IS NOT NULL"""
    )
    fun pendingCount(): Flow<Int>
}

@Database(entities = [LocalSession::class, TagRow::class], version = 1, exportSchema = false)
abstract class LocalDb : RoomDatabase() {
    abstract fun dao(): CountDao

    companion object {
        @Volatile private var instance: LocalDb? = null
        fun get(ctx: Context): LocalDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, LocalDb::class.java, "rfid_inventory.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build().also { instance = it }
        }
    }
}
