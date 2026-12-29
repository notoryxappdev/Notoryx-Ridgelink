package app.ridgelink.reticulum

import app.ridgelink.core.transport.RadioTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ReticulumPeer(
    val destinationHash: ByteArray,
    val identityHash: ByteArray,
    val name: String,
    val lastHeardEpochMs: Long,
) {
    val hashHex: String get() = destinationHash.joinToString("") { "%02x".format(it) }
}

sealed class ReticulumEvent {
    data class PeerAnnounced(val peer: ReticulumPeer) : ReticulumEvent()
    data class MessageReceived(val message: LxmfMessage) : ReticulumEvent()
    data class Status(val text: String) : ReticulumEvent()
}

class ReticulumSession(
    private val transport: RadioTransport,
    private val identity: ReticulumIdentity,
    private val scope: CoroutineScope,
) {
    val destinationHash: ByteArray = ReticulumIdentity.destinationHash(identity.hash, "lxmf", "delivery")
    private val decoder = ReticulumHdlc.Decoder()
    private var reader: Job? = null
    private val peersByHash = linkedMapOf<String, ReticulumPeer>()

    private val _peers = MutableStateFlow<List<ReticulumPeer>>(emptyList())
    val peers: StateFlow<List<ReticulumPeer>> = _peers.asStateFlow()
    private val _events = MutableSharedFlow<ReticulumEvent>(replay = 16, extraBufferCapacity = 32)
    val events: SharedFlow<ReticulumEvent> = _events.asSharedFlow()
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    suspend fun start() {
        reader?.cancel()
        reader = scope.launch {
            transport.incoming.collect { bytes ->
                decoder.offer(bytes).forEach { frame -> handle(frame) }
            }
        }
        transport.connect()
        announce()
        _ready.value = true
        _events.emit(ReticulumEvent.Status("Reticulum identity ${identity.hashHex.take(8)}"))
    }

    suspend fun stop() {
        reader?.cancel()
        reader = null
        _ready.value = false
        runCatching { transport.disconnect() }
    }

    suspend fun announce() {
        val packet = ReticulumPacket.announce(identity, destinationHash, "Ridgelink".toByteArray())
        transport.write(ReticulumHdlc.encode(packet.pack()))
    }

    suspend fun sendLxmf(destinationHash: ByteArray, title: String, content: String) {
        val packed = LxmfCodec.pack(identity, destinationHash, title, content)
        val packet = ReticulumPacket(
            packetType = RnsPacketType.DATA,
            destinationType = RnsDestinationType.SINGLE,
            destinationHash = destinationHash,
            context = 0,
            data = packed,
        )
        transport.write(ReticulumHdlc.encode(packet.pack()))
    }

    private suspend fun handle(frame: ByteArray) {
        val packet = runCatching { ReticulumPacket.unpack(frame) }.getOrNull() ?: return
        when (packet.packetType) {
            RnsPacketType.ANNOUNCE -> {
                if (packet.data.size < 64 + 10 + 10 + 64) return
                val publicKey = packet.data.copyOfRange(0, 64)
                val identityHash = ReticulumIdentity.sha256(publicKey).copyOf(16)
                val name = if (packet.data.size > 148) packet.data.copyOfRange(148, packet.data.size).decodeToString() else packet.destinationHash.joinToString("") { "%02x".format(it) }.take(8)
                val peer = ReticulumPeer(packet.destinationHash, identityHash, name.ifBlank { "peer" }, System.currentTimeMillis())
                peersByHash[peer.hashHex] = peer
                _peers.value = peersByHash.values.toList()
                _events.emit(ReticulumEvent.PeerAnnounced(peer))
            }
            RnsPacketType.DATA -> {
                val message = runCatching { LxmfCodec.unpack(packet.data) }.getOrNull() ?: return
                _events.emit(ReticulumEvent.MessageReceived(message))
            }
            else -> Unit
        }
    }
}
