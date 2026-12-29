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
    private var deviceConfig = ConfigProtos.Config.DeviceConfig.getDefaultInstance()
    private var positionConfig = ConfigProtos.Config.PositionConfig.getDefaultInstance()
    private var powerConfig = ConfigProtos.Config.PowerConfig.getDefaultInstance()
    private var networkConfig = ConfigProtos.Config.NetworkConfig.getDefaultInstance()
    private var displayConfig = ConfigProtos.Config.DisplayConfig.getDefaultInstance()
    private var bluetoothConfig = ConfigProtos.Config.BluetoothConfig.getDefaultInstance()
    private var mqttEnabled = false
    private var telemetryIntervalSecs = 0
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

    suspend fun sendBinary(toNode: Long, channelIndex: Int, payload: ByteArray): Long {
        val from = _myNodeNum.value ?: error("Radio is not ready")
        val packetId = nextPacketId()
        send(
            MeshCodec.binaryPacket(
                from = from.toInt(),
                to = toNode.toInt(),
                channel = channelIndex,
                payload = payload,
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

    suspend fun sendTraceroute(target: Long): Long {
        val from = _myNodeNum.value ?: error("Radio is not ready")
        val packetId = nextPacketId()
        send(
            MeshCodec.traceroutePacket(
                from = from.toInt(),
                to = target.toInt(),
                packetId = packetId.toInt(),
                hopLimit = _config.value.hopLimit.coerceAtLeast(1),
            ),
        )
        return packetId
    }

    fun channelShareUrl(): String = ChannelShare.encode(channels.values.toList(), loraConfig)

    suspend fun importChannelUrl(url: String) {
        val decoded = ChannelShare.decode(url)
        decoded.channels.forEach { setChannel(it) }
        if (decoded.lora.region != ConfigProtos.Config.LoRaConfig.RegionCode.UNSET) {
            setRadio(
                MeshMapper.regionName(decoded.lora.region),
                MeshMapper.presetName(decoded.lora.modemPreset),
                decoded.lora.hopLimit.takeIf { it != 0 } ?: _config.value.hopLimit,
            )
        }
    }

    suspend fun setDeviceRole(role: String) {
        val parsed = ConfigProtos.Config.DeviceConfig.Role.entries.firstOrNull { it.name == role }
            ?: ConfigProtos.Config.DeviceConfig.Role.CLIENT
        deviceConfig = deviceConfig.toBuilder().setRole(parsed).build()
        writeConfig(ConfigProtos.Config.newBuilder().setDevice(deviceConfig).build())
    }

    suspend fun setGpsMode(mode: String) {
        val parsed = ConfigProtos.Config.PositionConfig.GpsMode.entries.firstOrNull { it.name == mode }
            ?: ConfigProtos.Config.PositionConfig.GpsMode.DISABLED
        positionConfig = positionConfig.toBuilder().setGpsMode(parsed).build()
        writeConfig(ConfigProtos.Config.newBuilder().setPosition(positionConfig).build())
    }

    suspend fun setPowerSaving(enabled: Boolean) {
        powerConfig = powerConfig.toBuilder().setIsPowerSaving(enabled).build()
        writeConfig(ConfigProtos.Config.newBuilder().setPower(powerConfig).build())
    }

    suspend fun setNetwork(enabled: Boolean, ssid: String, psk: String) {
        val builder = networkConfig.toBuilder().setWifiEnabled(enabled).setWifiSsid(ssid)
        if (psk.isNotBlank()) builder.wifiPsk = psk
        networkConfig = builder.build()
        writeConfig(ConfigProtos.Config.newBuilder().setNetwork(networkConfig).build())
    }

    suspend fun setScreenOnSecs(seconds: Int) {
        displayConfig = displayConfig.toBuilder().setScreenOnSecs(seconds).build()
        writeConfig(ConfigProtos.Config.newBuilder().setDisplay(displayConfig).build())
    }

    suspend fun setBluetooth(enabled: Boolean, pin: Int) {
        bluetoothConfig = bluetoothConfig.toBuilder().setEnabled(enabled).setFixedPin(pin).build()
        writeConfig(ConfigProtos.Config.newBuilder().setBluetooth(bluetoothConfig).build())
    }

    suspend fun setMqttEnabled(enabled: Boolean) {
        mqttEnabled = enabled
        val module = org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.newBuilder()
            .setMqtt(
                org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.MQTTConfig.newBuilder()
                    .setEnabled(enabled)
                    .build(),
            )
            .build()
        writeModule(module)
    }

    suspend fun setTelemetryInterval(seconds: Int) {
        telemetryIntervalSecs = seconds
        val module = org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.newBuilder()
            .setTelemetry(
                org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.TelemetryConfig.newBuilder()
                    .setDeviceUpdateInterval(seconds)
                    .build(),
            )
            .build()
        writeModule(module)
    }

    suspend fun rebootIntoBleOta(sha256: ByteArray) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        send(MeshCodec.adminPacket(me.toInt(), me.toInt(), nextPacketId().toInt(), MeshCodec.rebootOta(sha256, sessionPasskey)))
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
                    requestStoredConfigs(me)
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
        if (config.hasLora()) loraConfig = config.lora
        if (config.hasDevice()) deviceConfig = config.device
        if (config.hasPosition()) positionConfig = config.position
        if (config.hasPower()) powerConfig = config.power
        if (config.hasNetwork()) networkConfig = config.network
        if (config.hasDisplay()) displayConfig = config.display
        if (config.hasBluetooth()) bluetoothConfig = config.bluetooth
        publishConfig()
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
            Portnums.PortNum.TRACEROUTE_APP -> ingestTraceroute(packet)
            Portnums.PortNum.PRIVATE_APP -> {
                _events.emit(
                    MeshEvent.BinaryReceived(
                        packetId = MeshMapper.unsigned(packet.id),
                        fromNode = from,
                        toNode = to,
                        channelIndex = packet.channel,
                        payload = decoded.payload.toByteArray(),
                    ),
                )
            }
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
            ownerLongName = MeshMapper.visibleText(user.longName)
            ownerShortName = MeshMapper.visibleText(user.shortName)
            publishConfig()
        }
        if (admin.hasGetConfigResponse()) ingestConfig(admin.getConfigResponse)
        if (admin.hasGetModuleConfigResponse()) ingestModule(admin.getModuleConfigResponse)
    }

    private suspend fun ingestModule(module: org.meshtastic.proto.ModuleConfigProtos.ModuleConfig) {
        if (module.hasMqtt()) mqttEnabled = module.mqtt.enabled
        if (module.hasTelemetry()) telemetryIntervalSecs = module.telemetry.deviceUpdateInterval
        publishConfig()
    }

    private suspend fun ingestTraceroute(packet: MeshProtos.MeshPacket) {
        val discovery = runCatching { MeshProtos.RouteDiscovery.parseFrom(packet.decoded.payload) }.getOrNull() ?: return
        fun hops(nodes: List<Int>, snrs: List<Int>) = nodes.mapIndexed { index, node ->
            app.ridgelink.core.model.TracerouteHop(
                nodeNum = MeshMapper.unsigned(node),
                snr = snrs.getOrNull(index)?.let { it / 4f },
            )
        }
        _events.emit(
            MeshEvent.TracerouteUpdated(
                app.ridgelink.core.model.TracerouteResult(
                    targetNode = MeshMapper.unsigned(packet.from),
                    towards = hops(discovery.routeList, discovery.snrTowardsList),
                    back = hops(discovery.routeBackList, discovery.snrBackList),
                    completedAtEpochMs = clockMs(),
                ),
            ),
        )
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
            userId = MeshMapper.visibleText(user.id).ifBlank { existing.userId },
            longName = MeshMapper.visibleText(user.longName).ifBlank { existing.longName },
            shortName = MeshMapper.visibleText(user.shortName).ifBlank { existing.shortName },
            hardwareModel = user.hwModel.name,
            kind = app.ridgelink.core.model.nodeKindFromMeshtasticRole(user.role.name),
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
            deviceRole = deviceConfig.role.name,
            gpsMode = positionConfig.gpsMode.name,
            powerSaving = powerConfig.isPowerSaving,
            wifiEnabled = networkConfig.wifiEnabled,
            wifiSsid = networkConfig.wifiSsid,
            screenOnSecs = displayConfig.screenOnSecs,
            bluetoothEnabled = bluetoothConfig.enabled,
            bluetoothPin = bluetoothConfig.fixedPin,
            mqttEnabled = mqttEnabled,
            telemetryIntervalSecs = telemetryIntervalSecs,
        )
        _config.value = snapshot
        _events.emit(MeshEvent.ConfigUpdated(snapshot))
    }

    private suspend fun requestStoredConfigs(me: Long) {
        val types = listOf(
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.DEVICE_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.POSITION_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.POWER_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.NETWORK_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.DISPLAY_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ConfigType.BLUETOOTH_CONFIG,
        )
        types.forEach { type ->
            send(
                MeshCodec.adminPacket(
                    me.toInt(),
                    me.toInt(),
                    nextPacketId().toInt(),
                    MeshCodec.getConfigRequest(type, sessionPasskey),
                    wantResponse = true,
                ),
            )
        }
        listOf(
            org.meshtastic.proto.AdminProtos.AdminMessage.ModuleConfigType.MQTT_CONFIG,
            org.meshtastic.proto.AdminProtos.AdminMessage.ModuleConfigType.TELEMETRY_CONFIG,
        ).forEach { type ->
            send(
                MeshCodec.adminPacket(
                    me.toInt(),
                    me.toInt(),
                    nextPacketId().toInt(),
                    MeshCodec.getModuleConfigRequest(type, sessionPasskey),
                    wantResponse = true,
                ),
            )
        }
    }

    private suspend fun writeConfig(config: ConfigProtos.Config) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        send(MeshCodec.adminPacket(me.toInt(), me.toInt(), nextPacketId().toInt(), MeshCodec.setConfig(config, sessionPasskey)))
        ingestConfig(config)
    }

    private suspend fun writeModule(module: org.meshtastic.proto.ModuleConfigProtos.ModuleConfig) {
        val me = _myNodeNum.value ?: error("Radio is not ready")
        send(
            MeshCodec.adminPacket(
                me.toInt(),
                me.toInt(),
                nextPacketId().toInt(),
                MeshCodec.setModuleConfig(module, sessionPasskey),
            ),
        )
        ingestModule(module)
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
