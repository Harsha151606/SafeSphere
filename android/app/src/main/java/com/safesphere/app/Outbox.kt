package com.safesphere.app

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** Coordinates, contact snapshots, SMS secrets and server replies are inside sealedEvent. */
@Entity(primaryKeys=["owner","id"], indices=[Index("owner","createdAt")])
data class EmergencyRow(val owner: Long, val id: String, val device: String,
    val kind: String, val createdAt: Long, val state: String, val serverAccepted: Boolean,
    val retries: Int, val retryAt: Long?, val sealedEvent: ByteArray)

@Entity(indices=[Index("owner","eventId","sequence")])
data class ChannelRecord(val owner: Long, val eventId: String, val channel: String, val state: String,
    val time: Long=System.currentTimeMillis(), @PrimaryKey(autoGenerate=true) val sequence: Long=0)

@Entity(primaryKeys=["gateway","id"],indices=[Index("expires")])
data class RelayRow(val gateway: Long, val id: String, val expires: Long, val packet: ByteArray, val state: String)

@Dao interface Outbox {
    @Query("SELECT * FROM EmergencyRow WHERE owner=:owner ORDER BY createdAt DESC")
    fun load(owner: Long): List<EmergencyRow>
    @Upsert fun save(row: EmergencyRow)
    @Insert fun append(record: ChannelRecord)
    @Query("SELECT * FROM ChannelRecord WHERE owner=:owner AND eventId=:id ORDER BY sequence DESC LIMIT 80")
    fun attempts(owner: Long,id: String): Flow<List<ChannelRecord>>
    @Insert(onConflict=OnConflictStrategy.IGNORE) fun receive(row: RelayRow): Long
    @Query("SELECT * FROM RelayRow WHERE gateway=:user AND id=:id") fun packet(user: Long,id: String): RelayRow?
    @Query("SELECT * FROM RelayRow WHERE gateway=:user AND state IN ('QUEUED','ACCEPTED') AND expires>:now LIMIT 32")
    fun pending(user: Long,now: Long): List<RelayRow>
    @Query("UPDATE RelayRow SET state=:state WHERE gateway=:user AND id=:id")
    fun mark(user: Long,id: String,state: String)
    @Query("DELETE FROM RelayRow WHERE expires<=:now") fun expire(now: Long)
}

@Database(entities=[EmergencyRow::class,ChannelRecord::class,RelayRow::class],version=1)
abstract class EmergencyDatabase : RoomDatabase() {
    abstract fun queue(): Outbox
    companion object {
        @Volatile private var instance: EmergencyDatabase?=null
        fun open(c: Context): EmergencyDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(c.applicationContext,EmergencyDatabase::class.java,"outbox.db")
                .build().also { instance=it }
        }
    }
}
enum class Stage { PENDING, ATTEMPTING, ACCEPTED, DELIVERED, FAILED, UNAVAILABLE, RETRYING, UNKNOWN }
fun smsStage(status: String)=when(status) {
    "CREATED" -> Stage.PENDING
    "ATTEMPTED" -> Stage.ATTEMPTING
    "ACCEPTED","SENT" -> Stage.ACCEPTED
    "DELIVERED" -> Stage.DELIVERED
    "FAILED" -> Stage.FAILED
    else -> Stage.UNKNOWN
}
object Backoff {
    fun millis(failures: Int) = (15000L shl (failures-1).coerceIn(0,7)).coerceAtMost(1_800_000L)
}
