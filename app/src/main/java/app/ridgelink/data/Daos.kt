package app.ridgelink.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NodeDao {
    @Query("SELECT * FROM nodes ORDER BY isLocal DESC, lastHeardEpochSec DESC")
    fun observeAll(): Flow<List<NodeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(node: NodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(nodes: List<NodeEntity>)

    @Query("DELETE FROM nodes")
    suspend fun clear()

    @Query("DELETE FROM nodes WHERE protocol = :protocol")
    suspend fun clearProtocol(protocol: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages ORDER BY timestampEpochMs ASC")
    fun observeAll(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationKey = :key ORDER BY timestampEpochMs ASC")
    fun observeConversation(key: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE packetId = :packetId LIMIT 1")
    suspend fun findByPacketId(packetId: Long): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status WHERE packetId = :packetId")
    suspend fun updateStatus(packetId: Long, status: String)

    @Query("UPDATE messages SET status = :status, retryCount = :retryCount, packetId = :packetId WHERE id = :id")
    suspend fun updateRetry(id: String, status: String, retryCount: Int, packetId: Long)

    @Query("SELECT conversationKey, MAX(timestampEpochMs) AS lastTs FROM messages GROUP BY conversationKey")
    fun observeConversationKeys(): Flow<List<ConversationPreview>>
}

data class ConversationPreview(
    val conversationKey: String,
    val lastTs: Long,
)

@Dao
interface ChannelDao {
    @Query("SELECT * FROM channels ORDER BY protocol ASC, `index` ASC")
    fun observeAll(): Flow<List<ChannelEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(channel: ChannelEntity)

    @Query("DELETE FROM channels")
    suspend fun clear()

    @Query("DELETE FROM channels WHERE protocol = :protocol")
    suspend fun clearProtocol(protocol: String)
}

@Dao
interface ConversationReadDao {
    @Query("SELECT * FROM conversation_reads")
    fun observeAll(): Flow<List<ConversationReadEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(read: ConversationReadEntity)
}

@Dao
interface WardriveDao {
    @Query("SELECT * FROM wardrive_points ORDER BY timestampEpochMs DESC")
    fun observeAll(): Flow<List<WardrivePointEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(points: List<WardrivePointEntity>)

    @Query("DELETE FROM wardrive_points")
    suspend fun clear()
}

@Dao
interface VoiceNoteDao {
    @Query("SELECT * FROM voice_notes ORDER BY timestampEpochMs DESC")
    fun observeAll(): Flow<List<VoiceNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: VoiceNoteEntity)
}
