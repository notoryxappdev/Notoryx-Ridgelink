package app.ridgelink.meshcore

object MeshCoreFrameRedactor {
    private val placeholder = "[redacted]".toByteArray(Charsets.UTF_8)

    fun redact(payload: ByteArray): ByteArray {
        if (payload.isEmpty()) return payload
        return when (payload[0].toInt() and 0xFF) {
            CompanionCodec.CMD_SEND_CHANNEL -> redactTail(payload, 7)
            CompanionCodec.CMD_SEND_TXT -> redactTail(payload, 13)
            CompanionCodec.RESP_CONTACT_MSG, CompanionCodec.RESP_CONTACT_MSG_V3 -> redactIncomingDirect(payload)
            CompanionCodec.RESP_CHANNEL_MSG, CompanionCodec.RESP_CHANNEL_MSG_V3 -> redactIncomingChannel(payload)
            else -> payload
        }
    }

    private fun redactIncomingDirect(payload: ByteArray): ByteArray {
        val v3 = (payload[0].toInt() and 0xFF) == CompanionCodec.RESP_CONTACT_MSG_V3
        var offset = 1
        if (v3) offset += 3
        offset += 6
        if (payload.size <= offset + 2) return payload
        val txtType = payload[offset + 1].toInt() and 0xFF
        offset += 2 + 4
        if (txtType == 2) offset += 4
        return redactTail(payload, offset)
    }

    private fun redactIncomingChannel(payload: ByteArray): ByteArray {
        val v3 = (payload[0].toInt() and 0xFF) == CompanionCodec.RESP_CHANNEL_MSG_V3
        var offset = 1
        if (v3) offset += 3
        offset += 3 + 4
        return redactTail(payload, offset)
    }

    private fun redactTail(payload: ByteArray, offset: Int): ByteArray {
        if (payload.size <= offset) return payload
        return payload.copyOf(offset) + placeholder
    }
}
