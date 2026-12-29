package app.ridgelink.data

import androidx.room.Entity

@Entity(tableName = "nodes", primaryKeys = ["protocol", "nodeNum"])
data class NodeEntity(
    val protocol: String,
    val nodeNum: Long,
    val userId: String,
    val longName: String,
    val shortName: String,
    val lastHeardEpochSec: Long?,
    val snr: Float?,
    val rssi: Int?,
    val batteryPercent: Int?,
    val voltage: Float?,
    val hopsAway: Int?,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Int?,
    val viaMqtt: Boolean,
    val isFavorite: Boolean,
    val isLocal: Boolean,
    val hardwareModel: String?,
    val kind: String = "COMPANION",
)

@Entity(tableName = "messages")
data class MessageEntity(
    @androidx.room.PrimaryKey val id: String,
    val conversationKey: String,
    val conversationKind: String,
    val fromNode: Long,
    val toNode: Long,
    val channelIndex: Int,
    val text: String,
    val timestampEpochMs: Long,
    val outgoing: Boolean,
    val status: String,
    val snr: Float?,
    val packetId: Long?,
    val retryCount: Int,
    val protocol: String,
)

@Entity(tableName = "channels", primaryKeys = ["protocol", "index"])
data class ChannelEntity(
    val protocol: String,
    val index: Int,
    val name: String,
    val role: String,
    val psk: ByteArray,
    val uplinkEnabled: Boolean,
    val downlinkEnabled: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChannelEntity) return false
        return protocol == other.protocol && index == other.index && name == other.name &&
            role == other.role && psk.contentEquals(other.psk)
    }

    override fun hashCode(): Int = protocol.hashCode() * 31 + index
}

@Entity(tableName = "conversation_reads")
data class ConversationReadEntity(
    @androidx.room.PrimaryKey val conversationKey: String,
    val lastReadEpochMs: Long,
)

@Entity(tableName = "wardrive_points")
data class WardrivePointEntity(
    @androidx.room.PrimaryKey val id: String,
    val sessionId: String,
    val timestampEpochMs: Long,
    val latitude: Double,
    val longitude: Double,
    val nodeNum: Long,
    val nodeName: String,
    val protocol: String,
    val snr: Float?,
    val rssi: Int?,
    val hopsAway: Int?,
)

@Entity(tableName = "voice_notes")
data class VoiceNoteEntity(
    @androidx.room.PrimaryKey val id: String,
    val fromNode: Long,
    val outgoing: Boolean,
    val timestampEpochMs: Long,
    val sampleRate: Int,
    val pcm: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VoiceNoteEntity) return false
        return id == other.id && pcm.contentEquals(other.pcm)
    }

    override fun hashCode(): Int = id.hashCode()
}
