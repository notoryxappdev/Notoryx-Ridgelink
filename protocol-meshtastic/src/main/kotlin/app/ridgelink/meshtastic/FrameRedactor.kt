package app.ridgelink.meshtastic

import com.google.protobuf.ByteString
import org.meshtastic.proto.MeshProtos
import org.meshtastic.proto.Portnums

object MeshtasticFrameRedactor {
    private val placeholder = ByteString.copyFromUtf8("[redacted]")

    fun redact(payload: ByteArray): ByteArray {
        redactToRadio(payload)?.let { return it }
        redactFromRadio(payload)?.let { return it }
        return payload
    }

    private fun redactToRadio(payload: ByteArray): ByteArray? {
        val message = runCatching { MeshCodec.decodeToRadio(payload) }.getOrNull() ?: return null
        if (!message.hasPacket()) return null
        if (!message.packet.hasDecoded()) return payload
        val redacted = redactPacket(message.packet) ?: return payload
        return MeshCodec.encodeToRadio(message.toBuilder().setPacket(redacted).build())
    }

    private fun redactFromRadio(payload: ByteArray): ByteArray? {
        val message = runCatching { MeshCodec.decodeFromRadio(payload) }.getOrNull() ?: return null
        if (!message.hasPacket()) return null
        if (!message.packet.hasDecoded()) return payload
        val redacted = redactPacket(message.packet) ?: return payload
        return MeshCodec.encodeFromRadio(message.toBuilder().setPacket(redacted).build())
    }

    private fun redactPacket(packet: MeshProtos.MeshPacket): MeshProtos.MeshPacket? {
        val port = packet.decoded.portnum
        if (port != Portnums.PortNum.TEXT_MESSAGE_APP && port != Portnums.PortNum.TEXT_MESSAGE_COMPRESSED_APP) {
            return null
        }
        val decoded = packet.decoded.toBuilder().setPayload(placeholder).build()
        return packet.toBuilder().setDecoded(decoded).build()
    }
}
