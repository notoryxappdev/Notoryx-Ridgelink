package app.ridgelink.meshcore

import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * In-process MeshCore companion used by the sample UI and protocol tests.
 */
class SampleCompanion : RadioTransport {
    override val kind: TransportKind = TransportKind.SAMPLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()

    private val selfKey = ByteArray(32) { (it + 1).toByte() }
    private val peerKey = ByteArray(32) { (0xA0 + it).toByte() }
    private val publicSecret = hex("8b3387e9c5cdea6ac9e5edbaa115cd72")
    private var queued = true
    private var nextAck = 0x51C0FF01

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        delay(40)
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        _state.value = TransportState.IDLE
    }

    suspend fun injectChannelText(index: Int, text: String) {
        emit(channelMessage(index, text))
    }

    override suspend fun write(payload: ByteArray) {
        if (payload.isEmpty()) return
        when (payload[0].toInt() and 0xFF) {
            CompanionCodec.CMD_APP_START -> emit(selfInfo())
            CompanionCodec.CMD_DEVICE_QUERY -> emit(deviceInfo())
            CompanionCodec.CMD_SET_TIME -> emit(byteArrayOf(CompanionCodec.RESP_OK.toByte()))
            CompanionCodec.CMD_GET_CONTACTS -> {
                emit(byteArrayOf(CompanionCodec.RESP_CONTACT_START.toByte()))
                emit(contactFrame(peerKey, "Hilltop", 44.97, -93.07, type = 2))
                emit(byteArrayOf(CompanionCodec.RESP_CONTACT_END.toByte()))
            }
            CompanionCodec.CMD_GET_CHANNEL -> {
                val index = payload.getOrElse(1) { 0 }.toInt() and 0xFF
                emit(channelInfo(index))
            }
            CompanionCodec.CMD_SET_CHANNEL -> emit(byteArrayOf(CompanionCodec.RESP_OK.toByte()))
            CompanionCodec.CMD_SEND_CHANNEL -> emit(sent(0))
            CompanionCodec.CMD_SEND_TXT -> {
                val ack = nextAck++
                emit(sent(ack))
                emit(ackPush(ack))
            }
            CompanionCodec.CMD_SYNC_NEXT -> {
                if (queued) {
                    queued = false
                    emit(channelMessage(0, "Hilltop: MeshCore sample channel is up."))
                } else {
                    emit(byteArrayOf(CompanionCodec.RESP_NO_MORE.toByte()))
                }
            }
            CompanionCodec.CMD_SELF_ADVERT -> {
                emit(byteArrayOf(CompanionCodec.RESP_OK.toByte()))
                emit(byteArrayOf(CompanionCodec.PUSH_ADVERT.toByte()) + peerKey)
            }
            else -> emit(byteArrayOf(CompanionCodec.RESP_ERROR.toByte(), 1))
        }
    }

    private suspend fun emit(frame: ByteArray) {
        incomingChannel.send(frame)
    }

    private fun selfInfo(): ByteArray {
        val name = "Ridgelink Core".toByteArray()
        val out = ByteArray(58 + name.size)
        out[0] = CompanionCodec.RESP_SELF_INFO.toByte()
        out[1] = 1
        out[2] = 20
        out[3] = 22
        selfKey.copyInto(out, 4)
        CompanionCodec.putInt(out, 36, (44.9537 * 1_000_000).toInt())
        CompanionCodec.putInt(out, 40, (-93.0900 * 1_000_000).toInt())
        name.copyInto(out, 58)
        return out
    }

    private fun deviceInfo(): ByteArray {
        val out = ByteArray(80)
        out[0] = CompanionCodec.RESP_DEVICE_INFO.toByte()
        out[1] = 3
        out[2] = 50
        out[3] = 8
        "sample".toByteArray().copyInto(out, 8)
        "MeshCore Sample".toByteArray().copyInto(out, 20)
        "1.12.0-sample".toByteArray().copyInto(out, 60)
        return out
    }

    private fun contactFrame(key: ByteArray, name: String, lat: Double, lon: Double, type: Int = 1): ByteArray {
        val out = ByteArray(148)
        out[0] = CompanionCodec.RESP_CONTACT.toByte()
        key.copyInto(out, 1)
        out[33] = type.toByte()
        name.toByteArray().copyInto(out, 100)
        CompanionCodec.putInt(out, 132, (System.currentTimeMillis() / 1000).toInt())
        CompanionCodec.putInt(out, 136, (lat * 1_000_000).toInt())
        CompanionCodec.putInt(out, 140, (lon * 1_000_000).toInt())
        CompanionCodec.putInt(out, 144, (System.currentTimeMillis() / 1000).toInt())
        return out
    }

    private fun channelInfo(index: Int): ByteArray {
        val out = ByteArray(50)
        out[0] = CompanionCodec.RESP_CHANNEL_INFO.toByte()
        out[1] = index.toByte()
        if (index == 0) {
            "Public".toByteArray().copyInto(out, 2)
            publicSecret.copyInto(out, 34)
        }
        return out
    }

    private fun sent(ack: Int): ByteArray {
        val out = ByteArray(10)
        out[0] = CompanionCodec.RESP_MSG_SENT.toByte()
        CompanionCodec.putInt(out, 2, ack)
        CompanionCodec.putInt(out, 6, 4_000)
        return out
    }

    private fun ackPush(ack: Int): ByteArray {
        val out = ByteArray(9)
        out[0] = CompanionCodec.PUSH_ACK.toByte()
        CompanionCodec.putInt(out, 1, ack)
        CompanionCodec.putInt(out, 5, 120)
        return out
    }

    private fun channelMessage(index: Int, text: String): ByteArray {
        val body = text.toByteArray()
        val out = ByteArray(8 + body.size)
        out[0] = CompanionCodec.RESP_CHANNEL_MSG.toByte()
        out[1] = index.toByte()
        out[2] = 0
        out[3] = 0
        CompanionCodec.putInt(out, 4, (System.currentTimeMillis() / 1000).toInt())
        body.copyInto(out, 8)
        return out
    }

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
