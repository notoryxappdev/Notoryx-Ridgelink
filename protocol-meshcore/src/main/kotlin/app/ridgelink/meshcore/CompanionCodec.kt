package app.ridgelink.meshcore

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MeshCore companion-radio frames from the public companion protocol.
 * A frame is one opcode byte plus a payload. Multi-byte integers are little-endian.
 */
object CompanionCodec {
    const val MAX_FRAME = 176
    const val CMD_APP_START = 0x01
    const val CMD_SEND_TXT = 0x02
    const val CMD_SEND_CHANNEL = 0x03
    const val CMD_GET_CONTACTS = 0x04
    const val CMD_SET_TIME = 0x06
    const val CMD_SELF_ADVERT = 0x07
    const val CMD_SYNC_NEXT = 0x0A
    const val CMD_DEVICE_QUERY = 0x16
    const val CMD_GET_CHANNEL = 0x1F
    const val CMD_SET_CHANNEL = 0x20

    const val RESP_OK = 0x00
    const val RESP_ERROR = 0x01
    const val RESP_CONTACT_START = 0x02
    const val RESP_CONTACT = 0x03
    const val RESP_CONTACT_END = 0x04
    const val RESP_SELF_INFO = 0x05
    const val RESP_MSG_SENT = 0x06
    const val RESP_CONTACT_MSG = 0x07
    const val RESP_CHANNEL_MSG = 0x08
    const val RESP_NO_MORE = 0x0A
    const val RESP_DEVICE_INFO = 0x0D
    const val RESP_CONTACT_MSG_V3 = 0x10
    const val RESP_CHANNEL_MSG_V3 = 0x11
    const val RESP_CHANNEL_INFO = 0x12
    const val PUSH_ADVERT = 0x80
    const val PUSH_ACK = 0x82
    const val PUSH_MSG_WAITING = 0x83
    const val PUSH_NEW_ADVERT = 0x8A

    const val TXT_PLAIN = 0

    fun appStart(appName: String = "Ridgelink"): ByteArray {
        val name = appName.toByteArray(Charsets.UTF_8)
        return byteArrayOf(CMD_APP_START.toByte(), 0, 0, 0, 0, 0, 0, 0) + name
    }

    fun deviceQuery(): ByteArray = byteArrayOf(CMD_DEVICE_QUERY.toByte(), 0x03)

    fun getContacts(): ByteArray = byteArrayOf(CMD_GET_CONTACTS.toByte())

    fun getChannel(index: Int): ByteArray = byteArrayOf(CMD_GET_CHANNEL.toByte(), index.toByte())

    fun setChannel(index: Int, name: String, secret: ByteArray): ByteArray {
        require(secret.size == 16) { "MeshCore channel secrets are 16 bytes" }
        val out = ByteArray(50)
        out[0] = CMD_SET_CHANNEL.toByte()
        out[1] = index.toByte()
        val nameBytes = name.toByteArray(Charsets.UTF_8).copyOf(32)
        nameBytes.copyInto(out, 2)
        secret.copyInto(out, 34)
        return out
    }

    fun sendChannel(index: Int, text: String, timestampSec: Int): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(7 + body.size)
        out[0] = CMD_SEND_CHANNEL.toByte()
        out[1] = TXT_PLAIN.toByte()
        out[2] = index.toByte()
        putInt(out, 3, timestampSec)
        body.copyInto(out, 7)
        return out
    }

    fun sendDirect(pubkeyPrefix: ByteArray, text: String, timestampSec: Int, attempt: Int = 0): ByteArray {
        require(pubkeyPrefix.size >= 6)
        val body = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(13 + body.size)
        out[0] = CMD_SEND_TXT.toByte()
        out[1] = TXT_PLAIN.toByte()
        out[2] = attempt.toByte()
        putInt(out, 3, timestampSec)
        pubkeyPrefix.copyOf(6).copyInto(out, 7)
        body.copyInto(out, 13)
        return out
    }

    fun syncNext(): ByteArray = byteArrayOf(CMD_SYNC_NEXT.toByte())

    fun selfAdvert(flood: Boolean = true): ByteArray =
        byteArrayOf(CMD_SELF_ADVERT.toByte(), if (flood) 0 else 1)

    fun setTime(epochSec: Int): ByteArray {
        val out = ByteArray(5)
        out[0] = CMD_SET_TIME.toByte()
        putInt(out, 1, epochSec)
        return out
    }

    fun parse(frame: ByteArray): CompanionFrame {
        require(frame.isNotEmpty()) { "empty companion frame" }
        return when (val code = frame[0].toInt() and 0xFF) {
            RESP_OK -> CompanionFrame.Ok
            RESP_ERROR -> CompanionFrame.Error(frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0)
            RESP_SELF_INFO -> CompanionFrame.SelfInfo(parseSelf(frame))
            RESP_DEVICE_INFO -> CompanionFrame.DeviceInfo(parseDevice(frame))
            RESP_CONTACT_START -> CompanionFrame.ContactsStart
            RESP_CONTACT, PUSH_NEW_ADVERT -> CompanionFrame.Contact(parseContact(frame))
            RESP_CONTACT_END -> CompanionFrame.ContactsEnd
            RESP_CHANNEL_INFO -> CompanionFrame.Channel(parseChannel(frame))
            RESP_MSG_SENT -> CompanionFrame.Sent(parseSent(frame))
            RESP_CONTACT_MSG, RESP_CONTACT_MSG_V3 -> CompanionFrame.DirectMessage(parseDirect(frame))
            RESP_CHANNEL_MSG, RESP_CHANNEL_MSG_V3 -> CompanionFrame.ChannelMessage(parseChannelMessage(frame))
            RESP_NO_MORE -> CompanionFrame.NoMoreMessages
            PUSH_ADVERT -> CompanionFrame.Advert(frame.copyOfRange(1, minOf(frame.size, 33)))
            PUSH_ACK -> CompanionFrame.Ack(parseAck(frame))
            PUSH_MSG_WAITING -> CompanionFrame.MessagesWaiting
            else -> CompanionFrame.Unknown(code, frame)
        }
    }

    private fun parseSelf(frame: ByteArray): SelfInfo {
        require(frame.size >= 58) { "self info too short" }
        val key = frame.copyOfRange(4, 36)
        val lat = getInt(frame, 36) / 1_000_000.0
        val lon = getInt(frame, 40) / 1_000_000.0
        val name = if (frame.size > 58) cString(frame.copyOfRange(58, frame.size)) else ""
        return SelfInfo(key, name, lat, lon, frame[2].toInt() and 0xFF)
    }

    private fun parseDevice(frame: ByteArray): DeviceInfo {
        val fw = frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
        val maxChannels = if (frame.size > 3) frame[3].toInt() and 0xFF else 8
        val model = if (frame.size >= 60) cString(frame.copyOfRange(20, 60)) else ""
        val version = if (frame.size >= 80) cString(frame.copyOfRange(60, 80)) else ""
        return DeviceInfo(fw, maxChannels, model, version)
    }

    private fun parseContact(frame: ByteArray): ContactInfo {
        require(frame.size >= 148) { "contact frame too short: ${frame.size}" }
        val key = frame.copyOfRange(1, 33)
        val name = cString(frame.copyOfRange(100, 132))
        val lastAdvert = getInt(frame, 132)
        val lat = getInt(frame, 136) / 1_000_000.0
        val lon = getInt(frame, 140) / 1_000_000.0
        // Contact type sits at byte 33: 1 chat, 2 repeater, 3 room, 4 sensor.
        val type = frame[33].toInt() and 0xFF
        return ContactInfo(key, name, lat, lon, lastAdvert.toLong() and 0xFFFF_FFFFL, type)
    }

    private fun parseChannel(frame: ByteArray): ChannelInfo {
        require(frame.size >= 50)
        // PACKET_CHANNEL_INFO name is 32 bytes at offset 2. Firmware writes it with
        // strcpy, so bytes after the first NUL can be leftover buffer contents.
        val name = cString(frame.copyOfRange(2, 34))
        val secret = frame.copyOfRange(34, 50)
        return ChannelInfo(frame[1].toInt() and 0xFF, name, secret)
    }

    private fun parseSent(frame: ByteArray): SentInfo {
        if (frame.size < 10) return SentInfo(0, 0, 0)
        return SentInfo(frame[1].toInt() and 0xFF, getInt(frame, 2), getInt(frame, 6))
    }

    private fun parseDirect(frame: ByteArray): DirectMessage {
        val v3 = (frame[0].toInt() and 0xFF) == RESP_CONTACT_MSG_V3
        var offset = 1
        val snr = if (v3) {
            val raw = frame[offset].toInt()
            offset += 3
            raw / 4f
        } else null
        val prefix = frame.copyOfRange(offset, offset + 6)
        offset += 6
        val pathLen = frame[offset].toInt() and 0xFF
        val txtType = frame[offset + 1].toInt() and 0xFF
        offset += 2
        val timestamp = getInt(frame, offset)
        offset += 4
        if (txtType == 2) offset += 4
        val text = frame.copyOfRange(offset, frame.size).toString(Charsets.UTF_8)
        return DirectMessage(prefix, pathLen, timestamp.toLong() and 0xFFFF_FFFFL, text, snr)
    }

    private fun parseChannelMessage(frame: ByteArray): ChannelMessage {
        val v3 = (frame[0].toInt() and 0xFF) == RESP_CHANNEL_MSG_V3
        var offset = 1
        val snr = if (v3) {
            val raw = frame[offset].toInt()
            offset += 3
            raw / 4f
        } else null
        val index = frame[offset].toInt() and 0xFF
        offset += 3
        val timestamp = getInt(frame, offset)
        val text = frame.copyOfRange(offset + 4, frame.size).toString(Charsets.UTF_8)
        return ChannelMessage(index, timestamp.toLong() and 0xFFFF_FFFFL, text, snr)
    }

    private fun parseAck(frame: ByteArray): AckInfo {
        val hash = if (frame.size >= 5) getInt(frame, 1) else 0
        val trip = if (frame.size >= 9) getInt(frame, 5) else 0
        return AckInfo(hash, trip)
    }

    fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    fun getInt(source: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(source, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    /** Decode a fixed-width or trailing UTF-8 field, stopping at the first NUL. */
    fun cString(bytes: ByteArray): String {
        val end = bytes.indexOf(0).let { if (it < 0) bytes.size else it }
        return bytes.copyOf(end).toString(Charsets.UTF_8).trim()
    }
}

object MeshCoreUsbFramer {
    const val HOST_TO_NODE: Byte = '<'.code.toByte()
    const val NODE_TO_HOST: Byte = '>'.code.toByte()

    fun encodeHost(payload: ByteArray): ByteArray = encode(HOST_TO_NODE, payload)

    fun encodeNode(payload: ByteArray): ByteArray = encode(NODE_TO_HOST, payload)

    private fun encode(marker: Byte, payload: ByteArray): ByteArray {
        require(payload.size <= CompanionCodec.MAX_FRAME)
        val out = ByteArray(3 + payload.size)
        out[0] = marker
        out[1] = (payload.size and 0xFF).toByte()
        out[2] = ((payload.size shr 8) and 0xFF).toByte()
        payload.copyInto(out, 3)
        return out
    }

    class Decoder(private val marker: Byte = NODE_TO_HOST) {
        private val buf = ArrayList<Byte>()

        fun offer(bytes: ByteArray): List<ByteArray> {
            bytes.forEach { buf += it }
            val frames = mutableListOf<ByteArray>()
            while (true) {
                val start = buf.indexOf(marker)
                if (start < 0) {
                    buf.clear()
                    break
                }
                if (start > 0) repeat(start) { buf.removeAt(0) }
                if (buf.size < 3) break
                val len = (buf[1].toInt() and 0xFF) or ((buf[2].toInt() and 0xFF) shl 8)
                if (len > CompanionCodec.MAX_FRAME) {
                    buf.removeAt(0)
                    continue
                }
                if (buf.size < 3 + len) break
                val payload = ByteArray(len) { buf[3 + it] }
                repeat(3 + len) { buf.removeAt(0) }
                frames += payload
            }
            return frames
        }
    }
}

sealed class CompanionFrame {
    data object Ok : CompanionFrame()
    data class Error(val code: Int) : CompanionFrame()
    data class SelfInfo(val info: app.ridgelink.meshcore.SelfInfo) : CompanionFrame()
    data class DeviceInfo(val info: app.ridgelink.meshcore.DeviceInfo) : CompanionFrame()
    data object ContactsStart : CompanionFrame()
    data class Contact(val contact: ContactInfo) : CompanionFrame()
    data object ContactsEnd : CompanionFrame()
    data class Channel(val channel: ChannelInfo) : CompanionFrame()
    data class Sent(val info: SentInfo) : CompanionFrame()
    data class DirectMessage(val message: app.ridgelink.meshcore.DirectMessage) : CompanionFrame()
    data class ChannelMessage(val message: app.ridgelink.meshcore.ChannelMessage) : CompanionFrame()
    data object NoMoreMessages : CompanionFrame()
    data class Advert(val publicKey: ByteArray) : CompanionFrame()
    data class Ack(val info: AckInfo) : CompanionFrame()
    data object MessagesWaiting : CompanionFrame()
    data class Unknown(val code: Int, val raw: ByteArray) : CompanionFrame()
}

data class SelfInfo(
    val publicKey: ByteArray,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val txPower: Int,
)

data class DeviceInfo(
    val firmwareCode: Int,
    val maxChannels: Int,
    val model: String,
    val version: String,
)

data class ContactInfo(
    val publicKey: ByteArray,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val lastAdvertEpochSec: Long,
    val type: Int = 1,
) {
    val prefix: ByteArray get() = publicKey.copyOf(6)
    val nodeNum: Long
        get() = ((publicKey[0].toLong() and 0xFF) shl 24) or
            ((publicKey[1].toLong() and 0xFF) shl 16) or
            ((publicKey[2].toLong() and 0xFF) shl 8) or
            (publicKey[3].toLong() and 0xFF)
}

data class ChannelInfo(val index: Int, val name: String, val secret: ByteArray)

data class SentInfo(val routeFlag: Int, val expectedAck: Int, val timeoutMs: Int)

data class DirectMessage(
    val pubkeyPrefix: ByteArray,
    val pathLen: Int,
    val timestampSec: Long,
    val text: String,
    val snr: Float?,
)

data class ChannelMessage(
    val channelIndex: Int,
    val timestampSec: Long,
    val text: String,
    val snr: Float?,
)

data class AckInfo(val ackHash: Int, val tripTimeMs: Int)
