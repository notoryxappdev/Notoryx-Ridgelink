package app.ridgelink.meshcore

import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode

sealed class MeshCoreEvent {
    data class HandshakeProgress(val stage: String) : MeshCoreEvent()
    data class HandshakeComplete(val myNodeNum: Long, val name: String) : MeshCoreEvent()
    data class NodeUpdated(val node: MeshNode) : MeshCoreEvent()
    data class ChannelUpdated(val channel: MeshChannel) : MeshCoreEvent()
    data class TextReceived(
        val fromNode: Long,
        val channelIndex: Int?,
        val text: String,
        val timestampEpochSec: Long,
        val snr: Float?,
        val direct: Boolean,
    ) : MeshCoreEvent()
    data class DeliveryUpdated(val ackHash: Int, val success: Boolean) : MeshCoreEvent()
    data class AdvertHeard(val publicKey: ByteArray) : MeshCoreEvent()
    data class ProtocolWarning(val message: String) : MeshCoreEvent()
}
