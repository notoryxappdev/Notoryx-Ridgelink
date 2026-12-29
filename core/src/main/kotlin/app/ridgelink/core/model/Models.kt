package app.ridgelink.core.model

/**
 * Radio families Ridgelink can speak. Meshtastic® and MeshCore share the
 * same session surface. Reticulum uses its own identity and LXMF path.
 */
enum class RadioProtocol {
    MESHTASTIC,
    MESHCORE,
    RETICULUM,
}

/** How a node presents itself on the mesh. */
enum class NodeKind {
    COMPANION,
    REPEATER,
    ROOM,
    SENSOR,
    UNKNOWN,
    ;

    val label: String
        get() = when (this) {
            COMPANION -> "Companion"
            REPEATER -> "Repeater"
            ROOM -> "Room server"
            SENSOR -> "Sensor"
            UNKNOWN -> "Node"
        }
}

fun nodeKindFromMeshCore(type: Int): NodeKind = when (type) {
    1 -> NodeKind.COMPANION
    2 -> NodeKind.REPEATER
    3 -> NodeKind.ROOM
    4 -> NodeKind.SENSOR
    else -> NodeKind.UNKNOWN
}

fun nodeKindFromMeshtasticRole(role: String?): NodeKind = when (role?.uppercase()) {
    "ROUTER", "ROUTER_CLIENT", "REPEATER", "ROUTER_LATE" -> NodeKind.REPEATER
    "SENSOR" -> NodeKind.SENSOR
    null, "" -> NodeKind.COMPANION
    else -> NodeKind.COMPANION
}

enum class ConnectionPhase {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    HANDSHAKING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

data class RadioDevice(
    val address: String,
    val name: String,
    val rssi: Int? = null,
    val protocol: RadioProtocol = RadioProtocol.MESHTASTIC,
    val bonded: Boolean = false,
    val link: String = "BLE",
)

data class ConnectionStatus(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val device: RadioDevice? = null,
    val message: String = "Not connected",
    val firmwareVersion: String? = null,
    val hardwareModel: String? = null,
    val myNodeNum: Long? = null,
)

data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Int? = null,
)

data class MeshNode(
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
    val position: GeoPoint?,
    val viaMqtt: Boolean = false,
    val isFavorite: Boolean = false,
    val isLocal: Boolean = false,
    val hardwareModel: String? = null,
    val protocol: RadioProtocol = RadioProtocol.MESHTASTIC,
    val kind: NodeKind = NodeKind.COMPANION,
) {
    val displayName: String
        get() = longName.ifBlank { shortName.ifBlank { userId.ifBlank { nodeIdHex(nodeNum) } } }
}

data class MeshChannel(
    val index: Int,
    val name: String,
    val role: ChannelRole,
    val psk: ByteArray = ByteArray(0),
    val uplinkEnabled: Boolean = false,
    val downlinkEnabled: Boolean = false,
    val protocol: RadioProtocol = RadioProtocol.MESHTASTIC,
) {
    val displayName: String
        get() = when {
            name.isNotBlank() -> name
            role == ChannelRole.PRIMARY -> "Primary"
            else -> "Channel $index"
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshChannel) return false
        return index == other.index &&
            name == other.name &&
            role == other.role &&
            psk.contentEquals(other.psk) &&
            uplinkEnabled == other.uplinkEnabled &&
            downlinkEnabled == other.downlinkEnabled &&
            protocol == other.protocol
    }

    override fun hashCode(): Int {
        var result = index
        result = 31 * result + name.hashCode()
        result = 31 * result + role.hashCode()
        result = 31 * result + psk.contentHashCode()
        result = 31 * result + uplinkEnabled.hashCode()
        result = 31 * result + downlinkEnabled.hashCode()
        result = 31 * result + protocol.hashCode()
        return result
    }
}

enum class ChannelRole {
    DISABLED,
    PRIMARY,
    SECONDARY,
}

enum class ConversationKind {
    CHANNEL,
    DIRECT,
}

data class ConversationId(
    val kind: ConversationKind,
    val key: String,
) {
    companion object {
        fun channel(index: Int) = ConversationId(ConversationKind.CHANNEL, "ch:$index")
        fun direct(nodeNum: Long) = ConversationId(ConversationKind.DIRECT, "dm:$nodeNum")
        fun meshCoreChannel(index: Int) = ConversationId(ConversationKind.CHANNEL, "mc:ch:$index")
        fun meshCoreDirect(nodeNum: Long) = ConversationId(ConversationKind.DIRECT, "mc:dm:$nodeNum")
        fun reticulumDirect(hashHex: String) = ConversationId(ConversationKind.DIRECT, "rn:dm:$hashHex")
    }
}

enum class MessageStatus {
    QUEUED,
    SENT,
    RETRYING,
    DELIVERED,
    FAILED,
    RECEIVED,
}

data class ChatMessage(
    val id: String,
    val conversation: ConversationId,
    val fromNode: Long,
    val toNode: Long,
    val channelIndex: Int,
    val text: String,
    val timestampEpochMs: Long,
    val outgoing: Boolean,
    val status: MessageStatus,
    val snr: Float? = null,
    val packetId: Long? = null,
    val retryCount: Int = 0,
    val protocol: RadioProtocol = RadioProtocol.MESHTASTIC,
)

data class TracerouteHop(
    val nodeNum: Long,
    val snr: Float?,
)

data class TracerouteResult(
    val targetNode: Long,
    val towards: List<TracerouteHop>,
    val back: List<TracerouteHop>,
    val completedAtEpochMs: Long,
)

data class RadioConfigSnapshot(
    val ownerLongName: String = "",
    val ownerShortName: String = "",
    val regionCode: String = "UNSET",
    val regionNumber: Int = 0,
    val modemPreset: String = "LONG_FAST",
    val modemPresetNumber: Int = 0,
    val hopLimit: Int = 3,
    val txPower: Int = 0,
    val usePreset: Boolean = true,
    val channels: List<MeshChannel> = emptyList(),
    val deviceRole: String = "CLIENT",
    val gpsMode: String = "DISABLED",
    val powerSaving: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiSsid: String = "",
    val screenOnSecs: Int = 0,
    val bluetoothEnabled: Boolean = true,
    val bluetoothPin: Int = 0,
    val mqttEnabled: Boolean = false,
    val telemetryIntervalSecs: Int = 0,
)

fun nodeIdHex(nodeNum: Long): String = "!%08x".format(nodeNum and 0xFFFF_FFFFL)

fun broadcastNodeNum(): Long = 0xFFFF_FFFFL
