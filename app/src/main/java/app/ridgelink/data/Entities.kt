package app.ridgelink.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "nodes")
data class NodeEntity(
    @PrimaryKey val nodeNum: Long,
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
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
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
)

@Entity(tableName = "channels")
data class ChannelEntity(
    @PrimaryKey val index: Int,
    val name: String,
    val role: String,
    val psk: ByteArray,
    val uplinkEnabled: Boolean,
    val downlinkEnabled: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChannelEntity) return false
        return index == other.index && name == other.name && role == other.role && psk.contentEquals(other.psk)
    }

    override fun hashCode(): Int = index
}
