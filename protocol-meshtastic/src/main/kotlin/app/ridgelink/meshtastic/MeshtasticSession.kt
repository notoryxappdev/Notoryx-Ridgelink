package app.ridgelink.meshtastic

import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioConfigSnapshot
import app.ridgelink.core.model.nodeIdHex
import app.ridgelink.core.transport.RadioTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.proto.ConfigProtos
import org.meshtastic.proto.MeshProtos
import org.meshtastic.proto.Portnums
import java.util.concurrent.atomic.AtomicInteger

/**
 * PhoneAPI session for a Meshtastic radio. Transport-agnostic: BLE, USB,
 * TCP and the sample radio all feed whole FromRadio protobufs.
 */
class MeshtasticSession(
    private val transport: RadioTransport,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val writeMutex = Mutex()
    private val packetIds = AtomicInteger((clockMs() and 0x7FFF_FFFF).toInt())
    private var reader: Job? = null

    private val _events = MutableSharedFlow<MeshEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<MeshEvent> = _events.asSharedFlow()

    private val _nodes = MutableStateFlow<Map<Long, MeshNode>>(emptyMap())
    val nodes: StateFlow<Map<Long, MeshNode>> = _nodes.asStateFlow()

    private val _config = MutableStateFlow(RadioConfigSnapshot())
    val config: StateFlow<RadioConfigSnapshot> = _config.asStateFlow()

    private val _myNodeNum = MutableStateFlow<Long?>(null)
    val myNodeNum: StateFlow<Long?> = _myNodeNum.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private var loraConfig: ConfigProtos.Config.LoRaConfig =
        ConfigProtos.Config.LoRaConfig.getDefaultInstance()
    private var ownerLongName: String = ""
    private var ownerShortName: String = ""
    private var sessionPasskey: ByteArray = ByteArray(0)
    private val channels = mutableMapOf<Int, MeshChannel>()
    private var firmwareVersion: String? = null
    private var hardwareModel: String? = null
    private var handshakeStage: HandshakeStage = HandshakeStage.IDLE
    private var expectedNonce: Int = 0

    val metadataFirmware: String? get() = firmwareVersion
    val metadataHardware: String? get() = hardwareModel

    suspend fun start() {
        handshakeStage = HandshakeStage.STAGE1
        expectedNonce = MeshCodec.CONFIG_NONCE
        _ready.value = false
        reader?.cancel()
        reader = scope.launch {
            transport.incoming.collect { bytes ->
                if (bytes.isEmpty()) return@collect
                runCatching { MeshCodec.decodeFromRadio(bytes) }
                    .onSuccess { handleFromRadio(it) }
                    .onFailure { _events.emit(MeshEvent.ProtocolWarning("Bad FromRadio: ${it.message}")) }
            }
        }
        kotlinx.coroutines.yield()
        send(MeshCodec.wantConfig(MeshCodec.CONFIG_NONCE))
        _events.emit(MeshEvent.HandshakeProgress("Reading radio config"))
    }

    suspend fun stop() {
        reader?.cancel()
        reader = null
        _ready.value = false
        handshakeStage = HandshakeStage.IDLE
        runCatching { send(MeshCodec.disconnect()) }
    }

    suspend fun sendText(toNode: Long, channelIndex: Int, text: String): Long {
        val from = _myNodeNum.value ?: error("Radio is not ready")
        val packetId = nextPacketId()
        send(
            MeshCodec.textPacket(
                from = from.toInt(),
                to = toNode.toInt(),
                channel = channelIndex,
                text = text,
                packetId = packetId.toInt(),
                hopLimit = _config.value.hopLimit.coerceAtLeast(1),
            ),
        )
        return packetId
    }

    suspend fun setOwner(longName: String, shortName: String) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        val admin = MeshCodec.setOwner(longName, shortName, sessionPasskey)
        send(MeshCodec.adminPacket(me.toInt(), me.toInt(), nextPacketId().toInt(), admin))
        ownerLongName = longName
        ownerShortName = shortName
        publishConfig()
    }

    suspend fun setRadio(region: String, preset: String, hopLimit: Int) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        val admin = MeshCodec.setLoRaConfig(
            current = loraConfig,
            region = MeshMapper.parseRegion(region),
            preset = MeshMapper.parsePreset(preset),
            hopLimit = hopLimit,
            sessionPasskey = sessionPasskey,
        )
        send(MeshCodec.adminPacket(me.toInt(), me.toInt(), nextPacketId().toInt(), admin))
    }

    suspend fun setChannel(channel: MeshChannel) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        val proto = org.meshtastic.proto.ChannelProtos.Channel.newBuilder()
            .setIndex(channel.index)
            .setRole(
                when (channel.role) {
                    app.ridgelink.core.model.ChannelRole.PRIMARY ->
                        org.meshtastic.proto.ChannelProtos.Channel.Role.PRIMARY
                    app.ridgelink.core.model.ChannelRole.SECONDARY ->
                        org.meshtastic.proto.ChannelProtos.Channel.Role.SECONDARY
                    app.ridgelink.core.model.ChannelRole.DISABLED ->
                        org.meshtastic.proto.ChannelProtos.Channel.Role.DISABLED
                },
            )
            .setSettings(
                org.meshtastic.proto.ChannelProtos.ChannelSettings.newBuilder()
                    .setName(channel.name)
                    .setPsk(com.google.protobuf.ByteString.copyFrom(channel.psk))
                    .setUplinkEnabled(channel.uplinkEnabled)
                    .setDownlinkEnabled(channel.downlinkEnabled)
                    .build(),
            )
            .build()
        val admin = MeshCodec.setChannel(proto, sessionPasskey)
        send(MeshCodec.adminPacket(me.toInt(), me.toInt(), nextPacketId().toInt(), admin))
        channels[channel.index] = channel
        publishConfig()
    }

    private suspend fun handleFromRadio(msg: MeshProtos.FromRadio) {
        when {
            msg.hasMyInfo() -> {
                val num = MeshMapper.unsigned(msg.myInfo.myNodeNum)
                _myNodeNum.value = num
            }
            msg.hasMetadata() -> {
                firmwareVersion = msg.metadata.firmwareVersion
                hardwareModel = msg.metadata.hwModel.name
            }
            msg.hasNodeInfo() -> ingestNode(msg.nodeInfo)
            msg.hasConfig() -> ingestConfig(msg.config)
            msg.hasChannel() -> ingestChannel(msg.channel)
            msg.hasConfigCompleteId() -> onConfigComplete(msg.configCompleteId)
            msg.hasPacket() -> ingestPacket(msg.packet)
            msg.rebooted -> {
                _ready.value = false
                _events.emit(MeshEvent.RadioRebooted("Radio rebooted"))
            }
        }
    }

    private suspend fun onConfigComplete(nonce: Int) {
        if (nonce != expectedNonce && handshakeStage != HandshakeStage.IDLE) {
            _events.emit(MeshEvent.ProtocolWarning("Unexpected config_complete_id $nonce"))
        }
        when (handshakeStage) {
            HandshakeStage.STAGE1 -> {
                handshakeStage = HandshakeStage.STAGE2
                expectedNonce = MeshCodec.NODE_INFO_NONCE
                delay(100)
                send(MeshCodec.heartbeat(1))
                delay(100)
                send(MeshCodec.wantConfig(MeshCodec.NODE_INFO_NONCE))
                _events.emit(MeshEvent.HandshakeProgress("Reading node database"))
            }
            HandshakeStage.STAGE2 -> {
                handshakeStage = HandshakeStage.READY
                _ready.value = true
                val me = _myNodeNum.value
                if (me != null) {
                    val admin = MeshCodec.getOwnerRequest()
                    send(
                        MeshCodec.adminPacket(
                            from = me.toInt(),
                            to = me.toInt(),
                            packetId = nextPacketId().toInt(),
                            admin = admin,
                            wantResponse = true,
                        ),
                    )
                    _events.emit(MeshEvent.HandshakeComplete(me))
                }
            }
            else -> Unit
        }
    }

    private suspend fun ingestNode(info: MeshProtos.NodeInfo) {
        val mapped = MeshMapper.nodeFromInfo(info, _myNodeNum.value)
        _nodes.value = _nodes.value + (mapped.nodeNum to mapped)
        if (mapped.isLocal) {
            ownerLongName = mapped.longName
            ownerShortName = mapped.shortName
            publishConfig()
        }
        _events.emit(MeshEvent.NodeUpdated(mapped))
    }

    private suspend fun ingestConfig(config: ConfigProtos.Config) {
        if (config.hasLora()) {
            loraConfig = config.lora
            publishConfig()
        }
    }

    private suspend fun ingestChannel(channel: org.meshtastic.proto.ChannelProtos.Channel) {
        val mapped = MeshMapper.channelOf(channel)
        channels[mapped.index] = mapped
        publishConfig()
        _events.emit(MeshEvent.ChannelUpdated(mapped))
    }

    private suspend fun ingestPacket(packet: MeshProtos.MeshPacket) {
        if (!packet.hasDecoded()) return
        val decoded = packet.decoded
        val from = MeshMapper.unsigned(packet.from)
        val to = MeshMapper.unsigned(packet.to)
        touchNodeFromPacket(packet)
        when (decoded.portnum) {
            Portnums.PortNum.TEXT_MESSAGE_APP,
            Portnums.PortNum.TEXT_MESSAGE_COMPRESSED_APP,
            -> {
                val text = MeshCodec.utf8(decoded.payload)
                _events.emit(
                    MeshEvent.TextReceived(
                        packetId = MeshMapper.unsigned(packet.id),
                        fromNode = from,
                        toNode = to,
                        channelIndex = packet.channel,
                        text = text,
                        rxTimeEpochSec = if (packet.hasRxTime()) MeshMapper.unsigned(packet.rxTime) else null,
                        snr = packet.rxSnr.takeIf { it != 0f },
                        rssi = if (packet.hasRxRssi()) packet.rxRssi else null,
                    ),
                )
            }
            Portnums.PortNum.NODEINFO_APP -> {
                val user = MeshCodec.decodeUser(decoded.payload)
                mergeUser(from, user)
            }
            Portnums.PortNum.POSITION_APP -> {
                val position = MeshCodec.decodePosition(decoded.payload)
                mergePosition(from, position)
            }
            Portnums.PortNum.TELEMETRY_APP -> {
                val telemetry = MeshCodec.decodeTelemetry(decoded.payload)
                if (telemetry.hasDeviceMetrics()) {
                    mergeTelemetry(from, telemetry.deviceMetrics)
                }
            }
            Portnums.PortNum.ADMIN_APP -> ingestAdmin(decoded.payload)
            Portnums.PortNum.ROUTING_APP -> ingestRouting(packet)
            else -> Unit
        }
    }

    private suspend fun ingestAdmin(payload: com.google.protobuf.ByteString) {
        val admin = MeshCodec.decodeAdmin(payload)
        if (admin.sessionPasskey.size() > 0) {
            sessionPasskey = admin.sessionPasskey.toByteArray()
        }
        if (admin.hasGetOwnerResponse()) {
            val user = admin.getOwnerResponse
            ownerLongName = user.longName
            ownerShortName = user.shortName
            publishConfig()
        }
    }

    private suspend fun ingestRouting(packet: MeshProtos.MeshPacket) {
        val decoded = packet.decoded
        if (decoded.requestId == 0) return
        val routing = runCatching {
            MeshProtos.Routing.parseFrom(decoded.payload)
        }.getOrNull() ?: return
        val success = routing.errorReason == MeshProtos.Routing.Error.NONE
        _events.emit(
            MeshEvent.DeliveryUpdated(
                packetId = MeshMapper.unsigned(decoded.requestId),
                success = success,
                detail = routing.errorReason.name,
            ),
        )
    }

    private fun touchNodeFromPacket(packet: MeshProtos.MeshPacket) {
        val from = MeshMapper.unsigned(packet.from)
        if (from == 0L) return
        val existing = _nodes.value[from]
        val nowSec = clockMs() / 1000
        val lastHeard = if (packet.hasRxTime()) MeshMapper.unsigned(packet.rxTime) else nowSec
        val hops = if (packet.hopStart >= packet.hopLimit && (packet.hopStart != 0 || packet.hasDecoded())) {
            packet.hopStart - packet.hopLimit
        } else {
            existing?.hopsAway
        }
        val updated = (existing ?: MeshNode(
            nodeNum = from,
            userId = nodeIdHex(from),
            longName = "",
            shortName = "",
            lastHeardEpochSec = lastHeard,
            snr = packet.rxSnr.takeIf { it != 0f },
            rssi = if (packet.hasRxRssi()) packet.rxRssi else null,
            batteryPercent = null,
            voltage = null,
            hopsAway = hops,
            position = null,
            isLocal = from == _myNodeNum.value,
        )).copy(
            lastHeardEpochSec = lastHeard,
            snr = packet.rxSnr.takeIf { it != 0f } ?: existing?.snr,
            rssi = if (packet.hasRxRssi()) packet.rxRssi else existing?.rssi,
            hopsAway = hops,
        )
        _nodes.value = _nodes.value + (from to updated)
    }

    private suspend fun mergeUser(nodeNum: Long, user: MeshProtos.User) {
        val existing = _nodes.value[nodeNum] ?: return
        val updated = existing.copy(
            userId = user.id.ifBlank { existing.userId },
            longName = user.longName.ifBlank { existing.longName },
            shortName = user.shortName.ifBlank { existing.shortName },
            hardwareModel = user.hwModel.name,
        )
        _nodes.value = _nodes.value + (nodeNum to updated)
        _events.emit(MeshEvent.NodeUpdated(updated))
    }

    private suspend fun mergePosition(nodeNum: Long, position: MeshProtos.Position) {
        val geo = MeshMapper.positionOf(position) ?: return
        val existing = _nodes.value[nodeNum] ?: return
        val updated = existing.copy(position = geo)
        _nodes.value = _nodes.value + (nodeNum to updated)
        _events.emit(MeshEvent.NodeUpdated(updated))
    }

    private suspend fun mergeTelemetry(nodeNum: Long, metrics: org.meshtastic.proto.TelemetryProtos.DeviceMetrics) {
        val existing = _nodes.value[nodeNum] ?: return
        val updated = existing.copy(
            batteryPercent = if (metrics.hasBatteryLevel()) metrics.batteryLevel else existing.batteryPercent,
            voltage = if (metrics.hasVoltage()) metrics.voltage else existing.voltage,
        )
        _nodes.value = _nodes.value + (nodeNum to updated)
        _events.emit(MeshEvent.NodeUpdated(updated))
    }

    private suspend fun publishConfig() {
        val snapshot = RadioConfigSnapshot(
            ownerLongName = ownerLongName,
            ownerShortName = ownerShortName,
            regionCode = MeshMapper.regionName(loraConfig.region),
            regionNumber = loraConfig.region.number,
            modemPreset = MeshMapper.presetName(loraConfig.modemPreset),
            modemPresetNumber = loraConfig.modemPreset.number,
            hopLimit = loraConfig.hopLimit.takeIf { it != 0 } ?: 3,
            txPower = loraConfig.txPower,
            usePreset = loraConfig.usePreset,
            channels = channels.values.sortedBy { it.index },
        )
        _config.value = snapshot
        _events.emit(MeshEvent.ConfigUpdated(snapshot))
    }

    private suspend fun send(message: MeshProtos.ToRadio) {
        writeMutex.withLock {
            transport.write(MeshCodec.encodeToRadio(message))
        }
    }

    private fun nextPacketId(): Long {
        val id = packetIds.incrementAndGet()
        return if (id == 0) packetIds.incrementAndGet().toLong() and 0xFFFF_FFFFL else id.toLong() and 0xFFFF_FFFFL
    }

    private enum class HandshakeStage { IDLE, STAGE1, STAGE2, READY }
}
