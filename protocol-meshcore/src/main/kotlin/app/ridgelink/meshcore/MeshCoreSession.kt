package app.ridgelink.meshcore

import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.model.nodeKindFromMeshCore
import app.ridgelink.core.transport.RadioTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Companion-radio session. Commands are issued one at a time, matching the
 * public MeshCore companion protocol.
 */
class MeshCoreSession(
    private val transport: RadioTransport,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private var reader: Job? = null
    private var processor: Job? = null
    private val frames = Channel<CompanionFrame>(Channel.UNLIMITED)
    private val responses = Channel<CompanionFrame>(Channel.UNLIMITED)
    private var awaitingResponse = false

    private val _events = MutableSharedFlow<MeshCoreEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<MeshCoreEvent> = _events.asSharedFlow()

    private val _nodes = MutableStateFlow<Map<Long, MeshNode>>(emptyMap())
    val nodes: StateFlow<Map<Long, MeshNode>> = _nodes.asStateFlow()

    private val _channels = MutableStateFlow<List<MeshChannel>>(emptyList())
    val channels: StateFlow<List<MeshChannel>> = _channels.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _myNodeNum = MutableStateFlow<Long?>(null)
    val myNodeNum: StateFlow<Long?> = _myNodeNum.asStateFlow()

    var firmwareVersion: String? = null
        private set
    var hardwareModel: String? = null
        private set
    var selfName: String = ""
        private set

    private val contactsByPrefix = mutableMapOf<String, ContactInfo>()

    suspend fun start() {
        _ready.value = false
        reader?.cancel()
        processor?.cancel()
        reader = scope.launch {
            transport.incoming.collect { frame ->
                if (frame.isEmpty()) return@collect
                val parsed = runCatching { CompanionCodec.parse(frame) }.getOrElse {
                    _events.emit(MeshCoreEvent.ProtocolWarning("Bad MeshCore frame: ${it.message}"))
                    return@collect
                }
                frames.send(parsed)
            }
        }
        processor = scope.launch {
            for (frame in frames) {
                if (awaitingResponse && !isPush(frame)) {
                    responses.send(frame)
                } else {
                    handlePush(frame)
                }
            }
        }
        kotlinx.coroutines.yield()
        _events.emit(MeshCoreEvent.HandshakeProgress("Starting MeshCore companion session"))
        val self = expect(CompanionCodec.appStart()) { it is CompanionFrame.SelfInfo } as CompanionFrame.SelfInfo
        selfName = self.info.name
        val local = contactNode(
            self.info.publicKey,
            self.info.name,
            self.info.latitude,
            self.info.longitude,
            local = true,
            kind = NodeKind.COMPANION,
        )
        _myNodeNum.value = local.nodeNum
        _nodes.value = _nodes.value + (local.nodeNum to local)
        _events.emit(MeshCoreEvent.NodeUpdated(local))

        val device = runCatching {
            expect(CompanionCodec.deviceQuery()) { it is CompanionFrame.DeviceInfo } as CompanionFrame.DeviceInfo
        }.getOrNull()
        firmwareVersion = device?.info?.version
        hardwareModel = device?.info?.model
        val maxChannels = device?.info?.maxChannels?.coerceIn(1, 8) ?: 8

        runCatching { command(CompanionCodec.setTime((clockMs() / 1000).toInt())) }
        loadContacts()
        repeat(maxChannels) { index ->
            val channel = runCatching {
                expect(CompanionCodec.getChannel(index)) { it is CompanionFrame.Channel } as CompanionFrame.Channel
            }.getOrNull()
            if (channel != null && channel.channel.name.isNotBlank()) {
                val mapped = MeshChannel(
                    index = channel.channel.index,
                    name = channel.channel.name,
                    role = if (channel.channel.index == 0) ChannelRole.PRIMARY else ChannelRole.SECONDARY,
                    psk = channel.channel.secret,
                    protocol = RadioProtocol.MESHCORE,
                )
                _channels.value = _channels.value.filter { it.index != mapped.index } + mapped
                _events.emit(MeshCoreEvent.ChannelUpdated(mapped))
            }
        }
        drainMessages()
        _ready.value = true
        _events.emit(MeshCoreEvent.HandshakeComplete(local.nodeNum, selfName))
    }

    suspend fun stop() {
        reader?.cancel()
        processor?.cancel()
        reader = null
        processor = null
        _ready.value = false
    }

    suspend fun sendChannel(index: Int, text: String): Int {
        val frame = expect(CompanionCodec.sendChannel(index, text, (clockMs() / 1000).toInt())) {
            it is CompanionFrame.Sent || it is CompanionFrame.Ok
        }
        return if (frame is CompanionFrame.Sent) frame.info.expectedAck else 0
    }

    suspend fun sendDirect(nodeNum: Long, text: String, attempt: Int = 0): Int {
        val contact = contactsByPrefix.values.firstOrNull { it.nodeNum == nodeNum }
            ?: error("Unknown MeshCore contact")
        val sent = expect(
            CompanionCodec.sendDirect(contact.prefix, text, (clockMs() / 1000).toInt(), attempt),
        ) { it is CompanionFrame.Sent } as CompanionFrame.Sent
        return sent.info.expectedAck
    }

    suspend fun sendSelfAdvert() {
        command(CompanionCodec.selfAdvert(flood = true))
    }

    suspend fun setChannel(index: Int, name: String, secret: ByteArray) {
        command(CompanionCodec.setChannel(index, name, secret))
        val mapped = MeshChannel(index, name, if (index == 0) ChannelRole.PRIMARY else ChannelRole.SECONDARY, secret, protocol = RadioProtocol.MESHCORE)
        _channels.value = _channels.value.filter { it.index != index } + mapped
        _events.emit(MeshCoreEvent.ChannelUpdated(mapped))
    }

    private suspend fun loadContacts() {
        mutex.withLock {
            awaitingResponse = true
            transport.write(CompanionCodec.getContacts())
            try {
                while (true) {
                    when (val frame = awaitResponse()) {
                        CompanionFrame.ContactsStart -> Unit
                        is CompanionFrame.Contact -> ingestContact(frame.contact)
                        CompanionFrame.ContactsEnd -> return
                        is CompanionFrame.Error -> error("GET_CONTACTS failed ${frame.code}")
                        else -> Unit
                    }
                }
            } finally {
                awaitingResponse = false
            }
        }
    }

    private suspend fun drainMessages() {
        while (true) {
            val frame = mutex.withLock {
                awaitingResponse = true
                try {
                    transport.write(CompanionCodec.syncNext())
                    awaitResponse()
                } finally {
                    awaitingResponse = false
                }
            }
            when (frame) {
                is CompanionFrame.DirectMessage -> ingestDirect(frame.message)
                is CompanionFrame.ChannelMessage -> ingestChannel(frame.message)
                CompanionFrame.NoMoreMessages -> return
                is CompanionFrame.Error -> return
                else -> Unit
            }
        }
    }

    private suspend fun handlePush(frame: CompanionFrame) {
        when (frame) {
            is CompanionFrame.Ack -> {
                _events.emit(MeshCoreEvent.DeliveryUpdated(frame.info.ackHash, success = true))
            }
            CompanionFrame.MessagesWaiting -> scope.launch { runCatching { drainMessages() } }
            is CompanionFrame.Advert -> _events.emit(MeshCoreEvent.AdvertHeard(frame.publicKey))
            is CompanionFrame.Contact -> ingestContact(frame.contact)
            is CompanionFrame.DirectMessage -> ingestDirect(frame.message)
            is CompanionFrame.ChannelMessage -> ingestChannel(frame.message)
            else -> Unit
        }
    }

    private suspend fun ingestContact(contact: ContactInfo) {
        contactsByPrefix[contact.prefix.joinToString("") { "%02x".format(it) }] = contact
        val node = contactNode(
            contact.publicKey,
            contact.name,
            contact.latitude,
            contact.longitude,
            local = false,
            kind = nodeKindFromMeshCore(contact.type),
        ).copy(lastHeardEpochSec = contact.lastAdvertEpochSec.takeIf { it > 0 })
        _nodes.value = _nodes.value + (node.nodeNum to node)
        _events.emit(MeshCoreEvent.NodeUpdated(node))
    }

    private suspend fun ingestDirect(message: DirectMessage) {
        val prefix = message.pubkeyPrefix.joinToString("") { "%02x".format(it) }
        val contact = contactsByPrefix[prefix]
        val from = contact?.nodeNum ?: prefixNode(message.pubkeyPrefix)
        _events.emit(
            MeshCoreEvent.TextReceived(
                fromNode = from,
                channelIndex = null,
                text = message.text,
                timestampEpochSec = message.timestampSec,
                snr = message.snr,
                direct = true,
            ),
        )
    }

    private suspend fun ingestChannel(message: ChannelMessage) {
        _events.emit(
            MeshCoreEvent.TextReceived(
                fromNode = 0,
                channelIndex = message.channelIndex,
                text = message.text,
                timestampEpochSec = message.timestampSec,
                snr = message.snr,
                direct = false,
            ),
        )
    }

    private suspend fun expect(command: ByteArray, accept: (CompanionFrame) -> Boolean): CompanionFrame =
        mutex.withLock {
            awaitingResponse = true
            try {
                transport.write(command)
                val frame = awaitResponse()
                if (frame is CompanionFrame.Error) error("MeshCore error ${frame.code}")
                if (!accept(frame) && frame !is CompanionFrame.Ok) {
                    _events.emit(MeshCoreEvent.ProtocolWarning("Unexpected MeshCore response ${frame::class.simpleName}"))
                }
                frame
            } finally {
                awaitingResponse = false
            }
        }

    private suspend fun command(command: ByteArray) {
        expect(command) { it is CompanionFrame.Ok || it is CompanionFrame.Sent }
    }

    private suspend fun awaitResponse(): CompanionFrame =
        withTimeout(8_000) { responses.receive() }

    private fun isPush(frame: CompanionFrame): Boolean =
        frame is CompanionFrame.Ack ||
            frame is CompanionFrame.MessagesWaiting ||
            frame is CompanionFrame.Advert

    private fun contactNode(
        publicKey: ByteArray,
        name: String,
        lat: Double,
        lon: Double,
        local: Boolean,
        kind: NodeKind = NodeKind.COMPANION,
    ): MeshNode {
        val info = ContactInfo(publicKey, name, lat, lon, 0)
        val position = if (lat != 0.0 || lon != 0.0) GeoPoint(lat, lon) else null
        return MeshNode(
            nodeNum = info.nodeNum,
            userId = publicKey.joinToString("") { "%02x".format(it) },
            longName = name,
            shortName = name.take(4),
            lastHeardEpochSec = clockMs() / 1000,
            snr = null,
            rssi = null,
            batteryPercent = null,
            voltage = null,
            hopsAway = null,
            position = position,
            isLocal = local,
            protocol = RadioProtocol.MESHCORE,
            hardwareModel = if (local) hardwareModel else null,
            kind = kind,
        )
    }

    private fun prefixNode(prefix: ByteArray): Long {
        val padded = prefix.copyOf(4)
        return ((padded[0].toLong() and 0xFF) shl 24) or
            ((padded[1].toLong() and 0xFF) shl 16) or
            ((padded[2].toLong() and 0xFF) shl 8) or
            (padded[3].toLong() and 0xFF)
    }
}
