package app.ridgelink.meshtastic

import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioConfigSnapshot

sealed class MeshEvent {
    data class HandshakeProgress(val stage: String) : MeshEvent()
    data class HandshakeComplete(val myNodeNum: Long) : MeshEvent()
    data class NodeUpdated(val node: MeshNode) : MeshEvent()
    data class ConfigUpdated(val snapshot: RadioConfigSnapshot) : MeshEvent()
    data class ChannelUpdated(val channel: MeshChannel) : MeshEvent()
    data class TextReceived(
        val packetId: Long,
        val fromNode: Long,
        val toNode: Long,
        val channelIndex: Int,
        val text: String,
        val rxTimeEpochSec: Long?,
        val snr: Float?,
        val rssi: Int?,
    ) : MeshEvent()
    data class DeliveryUpdated(val packetId: Long, val success: Boolean, val detail: String) : MeshEvent()
    data class TracerouteUpdated(val result: app.ridgelink.core.model.TracerouteResult) : MeshEvent()
    data class RadioRebooted(val reason: String) : MeshEvent()
    data class BinaryReceived(
        val packetId: Long,
        val fromNode: Long,
        val toNode: Long,
        val channelIndex: Int,
        val payload: ByteArray,
    ) : MeshEvent()
    data class ProtocolWarning(val message: String) : MeshEvent()
}
