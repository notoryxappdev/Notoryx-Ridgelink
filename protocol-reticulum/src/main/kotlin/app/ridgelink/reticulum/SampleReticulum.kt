package app.ridgelink.reticulum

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

class SampleReticulum : RadioTransport {
    override val kind: TransportKind = TransportKind.SAMPLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val decoder = ReticulumHdlc.Decoder()
    val peer: ReticulumIdentity = ReticulumIdentity.generate()
    val peerDestination: ByteArray = ReticulumIdentity.destinationHash(peer.hash, "lxmf", "delivery")

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        delay(40)
        _state.value = TransportState.CONNECTED
        val announce = ReticulumPacket.announce(peer, peerDestination, "RidgePeer".toByteArray())
        incomingChannel.send(ReticulumHdlc.encode(announce.pack()))
        delay(40)
        val hello = LxmfCodec.pack(peer, peerDestination, "hello", "Sample LXMF path is up.")
        val packet = ReticulumPacket(RnsPacketType.DATA, RnsDestinationType.SINGLE, peerDestination, 0, hello)
        incomingChannel.send(ReticulumHdlc.encode(packet.pack()))
    }

    override suspend fun disconnect() {
        _state.value = TransportState.IDLE
    }

    override suspend fun write(payload: ByteArray) {
        decoder.offer(payload).forEach { frame ->
            val packet = runCatching { ReticulumPacket.unpack(frame) }.getOrNull() ?: return@forEach
            if (packet.packetType == RnsPacketType.DATA) {
                val incoming = runCatching { LxmfCodec.unpack(packet.data) }.getOrNull() ?: return@forEach
                val reply = LxmfCodec.pack(peer, incoming.sourceHash, "ack", "RidgePeer heard: ${incoming.content}")
                val replyPacket = ReticulumPacket(RnsPacketType.DATA, RnsDestinationType.SINGLE, incoming.sourceHash, 0, reply)
                incomingChannel.send(ReticulumHdlc.encode(replyPacket.pack()))
            }
        }
    }
}

class TcpReticulumTransport(
    private val host: String,
    private val port: Int,
    private val scope: kotlinx.coroutines.CoroutineScope,
) : RadioTransport {
    override val kind: TransportKind = TransportKind.TCP
    private val pipe = app.ridgelink.core.transport.TcpBytePipe(host, port, scope)
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private var reader: kotlinx.coroutines.Job? = null

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        pipe.open()
        reader = pipe.startReader(
            onBytes = { incomingChannel.trySend(it) },
            onClosed = { _state.value = TransportState.FAILED },
        )
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        reader?.cancel()
        pipe.close()
        _state.value = TransportState.IDLE
    }

    override suspend fun write(payload: ByteArray) {
        pipe.write(payload)
    }
}
