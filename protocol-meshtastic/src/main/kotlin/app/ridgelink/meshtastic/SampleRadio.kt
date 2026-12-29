package app.ridgelink.meshtastic

import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import com.google.protobuf.ByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.meshtastic.proto.AdminProtos
import org.meshtastic.proto.ChannelProtos
import org.meshtastic.proto.ConfigProtos
import org.meshtastic.proto.MeshProtos
import org.meshtastic.proto.Portnums
import org.meshtastic.proto.TelemetryProtos

/**
 * In-process Meshtastic radio used for UI demos, screenshots, and handshake tests.
 * Speaks the same ToRadio/FromRadio envelopes as a real device.
 */
class SampleRadio(
    private val scope: CoroutineScope,
) : RadioTransport {
    override val kind: TransportKind = TransportKind.SAMPLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()

    private val myNodeNum = 0x51D6E001
    private var ownerLong = "Ridgelink Demo"
    private var ownerShort = "RDGE"
    private var region = ConfigProtos.Config.LoRaConfig.RegionCode.US
    private var preset = ConfigProtos.Config.LoRaConfig.ModemPreset.LONG_FAST
    private var hopLimit = 3
    private var deviceRole = ConfigProtos.Config.DeviceConfig.Role.CLIENT
    private var gpsMode = ConfigProtos.Config.PositionConfig.GpsMode.ENABLED
    private var powerSaving = false
    private var wifiEnabled = false
    private var wifiSsid = ""
    private var screenOnSecs = 60
    private var bluetoothEnabled = true
    private var bluetoothPin = 123456
    private var mqttEnabled = false
    private var telemetryInterval = 900
    private var retryNakPending = true
    private val passkey = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        delay(150)
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        _state.value = TransportState.IDLE
    }

    suspend fun injectChannelText(text: String, from: Int = 0xA11CE001.toInt(), channel: Int = 0) {
        emitIncomingText(from, MeshCodec.BROADCAST, channel, text, (System.currentTimeMillis() and 0x7FFF_FFFF).toInt())
    }

    override suspend fun write(payload: ByteArray) {
        val toRadio = MeshCodec.decodeToRadio(payload)
        when {
            toRadio.wantConfigId == MeshCodec.CONFIG_NONCE -> emitStage1()
            toRadio.wantConfigId == MeshCodec.NODE_INFO_NONCE -> emitStage2()
            toRadio.hasHeartbeat() -> Unit
            toRadio.hasPacket() -> handlePacket(toRadio.packet)
            toRadio.disconnect -> disconnect()
        }
    }

    private suspend fun emitStage1() {
        emit(fromRadio { myInfo = myInfo() })
        emit(fromRadio { metadata = metadata() })
        emit(fromRadio { nodeInfo = localNode() })
        emit(fromRadio { channel = primaryChannel() })
        emit(fromRadio { channel = secondaryChannel() })
        emit(fromRadio { config = loraConfigMessage() })
        emit(fromRadio { config = deviceConfigMessage() })
        emit(fromRadio { config = positionConfigMessage() })
        emit(fromRadio { config = powerConfigMessage() })
        emit(fromRadio { config = networkConfigMessage() })
        emit(fromRadio { config = displayConfigMessage() })
        emit(fromRadio { config = bluetoothConfigMessage() })
        emit(fromRadio { configCompleteId = MeshCodec.CONFIG_NONCE })
    }

    private suspend fun emitStage2() {
        emit(fromRadio { myInfo = myInfo() })
        emit(fromRadio { nodeInfo = localNode() })
        samplePeers().forEach { emit(fromRadio { nodeInfo = it }) }
        emit(fromRadio { configCompleteId = MeshCodec.NODE_INFO_NONCE })
        delay(80)
        emitIncomingText(
            from = 0xA11CE001.toInt(),
            to = MeshCodec.BROADCAST,
            channel = 0,
            text = "Ridge net is up. Anyone copy?",
            packetId = 1001,
        )
        emitIncomingText(
            from = 0xB0B00002.toInt(),
            to = myNodeNum,
            channel = 0,
            text = "Direct check from Overlook.",
            packetId = 1002,
        )
    }

    private suspend fun handlePacket(packet: MeshProtos.MeshPacket) {
        if (!packet.hasDecoded()) return
        when (packet.decoded.portnum) {
            Portnums.PortNum.TEXT_MESSAGE_APP -> {
                delay(40)
                val text = MeshCodec.utf8(packet.decoded.payload)
                if (text == "please-retry" && retryNakPending) {
                    retryNakPending = false
                    emitRoutingNak(packet)
                } else {
                    emit(
                        fromRadio {
                            this.packet = MeshProtos.MeshPacket.newBuilder()
                                .setFrom(myNodeNum)
                                .setTo(packet.to)
                                .setChannel(packet.channel)
                                .setDecoded(packet.decoded)
                                .setId(packet.id)
                                .setRxTime((System.currentTimeMillis() / 1000).toInt())
                                .build()
                        },
                    )
                    emitRoutingAck(packet)
                }
            }
            Portnums.PortNum.TRACEROUTE_APP -> emitTraceroute(packet)
            Portnums.PortNum.ADMIN_APP -> handleAdmin(packet)
            Portnums.PortNum.PRIVATE_APP -> {
                delay(20)
                emit(
                    fromRadio {
                        this.packet = MeshProtos.MeshPacket.newBuilder()
                            .setFrom(0xA11CE001.toInt())
                            .setTo(packet.to)
                            .setChannel(packet.channel)
                            .setDecoded(packet.decoded)
                            .setId(packet.id + 17)
                            .setRxTime((System.currentTimeMillis() / 1000).toInt())
                            .build()
                    },
                )
            }
            else -> Unit
        }
    }

    private suspend fun handleAdmin(packet: MeshProtos.MeshPacket) {
        val admin = MeshCodec.decodeAdmin(packet.decoded.payload)
        when {
            admin.getOwnerRequest -> {
                val user = MeshProtos.User.newBuilder()
                    .setId("!%08x".format(myNodeNum))
                    .setLongName(ownerLong)
                    .setShortName(ownerShort)
                    .build()
                val response = AdminProtos.AdminMessage.newBuilder()
                    .setGetOwnerResponse(user)
                    .setSessionPasskey(ByteString.copyFrom(passkey))
                    .build()
                emitAdmin(response, packet.id)
            }
            admin.hasSetOwner() -> {
                ownerLong = admin.setOwner.longName
                ownerShort = admin.setOwner.shortName
            }
            admin.hasSetConfig() && admin.setConfig.hasLora() -> {
                region = admin.setConfig.lora.region
                preset = admin.setConfig.lora.modemPreset
                hopLimit = admin.setConfig.lora.hopLimit
            }
            admin.hasSetConfig() && admin.setConfig.hasDevice() -> deviceRole = admin.setConfig.device.role
            admin.hasSetConfig() && admin.setConfig.hasPosition() -> gpsMode = admin.setConfig.position.gpsMode
            admin.hasSetConfig() && admin.setConfig.hasPower() -> powerSaving = admin.setConfig.power.isPowerSaving
            admin.hasSetConfig() && admin.setConfig.hasNetwork() -> {
                wifiEnabled = admin.setConfig.network.wifiEnabled
                wifiSsid = admin.setConfig.network.wifiSsid
            }
            admin.hasSetConfig() && admin.setConfig.hasDisplay() -> screenOnSecs = admin.setConfig.display.screenOnSecs
            admin.hasSetConfig() && admin.setConfig.hasBluetooth() -> {
                bluetoothEnabled = admin.setConfig.bluetooth.enabled
                bluetoothPin = admin.setConfig.bluetooth.fixedPin
            }
            admin.hasSetModuleConfig() && admin.setModuleConfig.hasMqtt() -> mqttEnabled = admin.setModuleConfig.mqtt.enabled
            admin.hasSetModuleConfig() && admin.setModuleConfig.hasTelemetry() ->
                telemetryInterval = admin.setModuleConfig.telemetry.deviceUpdateInterval
            admin.hasGetConfigRequest() -> emitConfigResponse(admin.getConfigRequest, packet.id)
            admin.hasGetModuleConfigRequest() -> emitModuleResponse(admin.getModuleConfigRequest, packet.id)
            admin.hasSetChannel() -> Unit
            admin.hasOtaRequest() -> {
                emit(
                    fromRadio {
                        this.packet = MeshProtos.MeshPacket.newBuilder()
                            .setFrom(myNodeNum)
                            .setTo(myNodeNum)
                            .setDecoded(
                                MeshProtos.Data.newBuilder()
                                    .setPortnum(Portnums.PortNum.ADMIN_APP)
                                    .setPayload(ByteString.EMPTY)
                                    .build(),
                            )
                            .build()
                    },
                )
            }
        }
    }

    private suspend fun emitConfigResponse(type: AdminProtos.AdminMessage.ConfigType, requestId: Int) {
        val config = when (type) {
            AdminProtos.AdminMessage.ConfigType.DEVICE_CONFIG -> deviceConfigMessage()
            AdminProtos.AdminMessage.ConfigType.POSITION_CONFIG -> positionConfigMessage()
            AdminProtos.AdminMessage.ConfigType.POWER_CONFIG -> powerConfigMessage()
            AdminProtos.AdminMessage.ConfigType.NETWORK_CONFIG -> networkConfigMessage()
            AdminProtos.AdminMessage.ConfigType.DISPLAY_CONFIG -> displayConfigMessage()
            AdminProtos.AdminMessage.ConfigType.BLUETOOTH_CONFIG -> bluetoothConfigMessage()
            AdminProtos.AdminMessage.ConfigType.LORA_CONFIG -> loraConfigMessage()
            else -> return
        }
        emitAdmin(AdminProtos.AdminMessage.newBuilder().setGetConfigResponse(config).build(), requestId)
    }

    private suspend fun emitModuleResponse(type: AdminProtos.AdminMessage.ModuleConfigType, requestId: Int) {
        val module = when (type) {
            AdminProtos.AdminMessage.ModuleConfigType.MQTT_CONFIG ->
                org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.newBuilder()
                    .setMqtt(
                        org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.MQTTConfig.newBuilder()
                            .setEnabled(mqttEnabled)
                            .build(),
                    )
                    .build()
            AdminProtos.AdminMessage.ModuleConfigType.TELEMETRY_CONFIG ->
                org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.newBuilder()
                    .setTelemetry(
                        org.meshtastic.proto.ModuleConfigProtos.ModuleConfig.TelemetryConfig.newBuilder()
                            .setDeviceUpdateInterval(telemetryInterval)
                            .build(),
                    )
                    .build()
            else -> return
        }
        emitAdmin(AdminProtos.AdminMessage.newBuilder().setGetModuleConfigResponse(module).build(), requestId)
    }

    private suspend fun emitAdmin(admin: AdminProtos.AdminMessage, requestId: Int) {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.ADMIN_APP)
            .setPayload(admin.toByteString())
            .setRequestId(requestId)
            .build()
        emit(
            fromRadio {
                packet = MeshProtos.MeshPacket.newBuilder()
                    .setFrom(myNodeNum)
                    .setTo(myNodeNum)
                    .setDecoded(data)
                    .setId(requestId + 17)
                    .build()
            },
        )
    }

    private suspend fun emitTraceroute(original: MeshProtos.MeshPacket) {
        val discovery = MeshProtos.RouteDiscovery.newBuilder()
            .addRoute(myNodeNum)
            .addRoute(0xA11CE001.toInt())
            .addSnrTowards(24)
            .addRouteBack(original.to)
            .addRouteBack(0xA11CE001.toInt())
            .addSnrBack(18)
            .build()
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.TRACEROUTE_APP)
            .setPayload(discovery.toByteString())
            .setRequestId(original.id)
            .build()
        emit(
            fromRadio {
                packet = MeshProtos.MeshPacket.newBuilder()
                    .setFrom(original.to)
                    .setTo(myNodeNum)
                    .setDecoded(data)
                    .setId(original.id + 9)
                    .build()
            },
        )
    }

    private suspend fun emitRoutingNak(original: MeshProtos.MeshPacket) {
        val routing = MeshProtos.Routing.newBuilder()
            .setErrorReason(MeshProtos.Routing.Error.NO_ROUTE)
            .build()
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.ROUTING_APP)
            .setPayload(routing.toByteString())
            .setRequestId(original.id)
            .build()
        emit(
            fromRadio {
                packet = MeshProtos.MeshPacket.newBuilder()
                    .setFrom(myNodeNum)
                    .setTo(myNodeNum)
                    .setDecoded(data)
                    .setId(original.id + 4)
                    .build()
            },
        )
    }

    private suspend fun emitRoutingAck(original: MeshProtos.MeshPacket) {
        val routing = MeshProtos.Routing.newBuilder()
            .setErrorReason(MeshProtos.Routing.Error.NONE)
            .build()
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.ROUTING_APP)
            .setPayload(routing.toByteString())
            .setRequestId(original.id)
            .build()
        emit(
            fromRadio {
                packet = MeshProtos.MeshPacket.newBuilder()
                    .setFrom(original.to)
                    .setTo(myNodeNum)
                    .setDecoded(data)
                    .setId(original.id + 3)
                    .build()
            },
        )
    }

    private suspend fun emitIncomingText(
        from: Int,
        to: Int,
        channel: Int,
        text: String,
        packetId: Int,
    ) {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.TEXT_MESSAGE_APP)
            .setPayload(ByteString.copyFromUtf8(text))
            .build()
        emit(
            fromRadio {
                packet = MeshProtos.MeshPacket.newBuilder()
                    .setFrom(from)
                    .setTo(to)
                    .setChannel(channel)
                    .setDecoded(data)
                    .setId(packetId)
                    .setRxTime((System.currentTimeMillis() / 1000).toInt())
                    .setRxSnr(6.5f)
                    .setRxRssi(-92)
                    .setHopLimit(2)
                    .setHopStart(3)
                    .build()
            },
        )
    }

    private fun myInfo(): MeshProtos.MyNodeInfo =
        MeshProtos.MyNodeInfo.newBuilder()
            .setMyNodeNum(myNodeNum)
            .setNodedbCount(4)
            .setMinAppVersion(30200)
            .build()

    private fun metadata(): MeshProtos.DeviceMetadata =
        MeshProtos.DeviceMetadata.newBuilder()
            .setFirmwareVersion("2.6.11.sample")
            .setHwModel(MeshProtos.HardwareModel.HELTEC_V3)
            .setRole(ConfigProtos.Config.DeviceConfig.Role.CLIENT)
            .build()

    private fun localNode(): MeshProtos.NodeInfo = node(
        num = myNodeNum,
        longName = ownerLong,
        shortName = ownerShort,
        lat = 44.9537,
        lon = -93.0900,
        snr = 0f,
        battery = 86,
        lastHeard = nowSec(),
        hops = 0,
    )

    private fun samplePeers(): List<MeshProtos.NodeInfo> = listOf(
        node(0xA11CE001.toInt(), "West 7th Relay", "W7TH", 44.9412, -93.1184, 8.25f, 74, nowSec() - 40, 0, ConfigProtos.Config.DeviceConfig.Role.ROUTER),
        node(0xB0B00002.toInt(), "Overlook", "OVER", 44.9688, -93.0711, 4.5f, 51, nowSec() - 180, 1),
        node(0xC0FFEE03.toInt(), "River Gauge", "RIVR", 44.9340, -93.0855, -2.0f, 19, nowSec() - 900, 2, ConfigProtos.Config.DeviceConfig.Role.SENSOR),
        node(0xD00D0004.toInt(), "No Fix Yet", "NFIX", null, null, 1.0f, 63, nowSec() - 30, 1),
    )

    private fun node(
        num: Int,
        longName: String,
        shortName: String,
        lat: Double?,
        lon: Double?,
        snr: Float,
        battery: Int,
        lastHeard: Int,
        hops: Int,
        role: ConfigProtos.Config.DeviceConfig.Role = ConfigProtos.Config.DeviceConfig.Role.CLIENT,
    ): MeshProtos.NodeInfo {
        val user = MeshProtos.User.newBuilder()
            .setId("!%08x".format(num))
            .setLongName(longName)
            .setShortName(shortName)
            .setHwModel(MeshProtos.HardwareModel.HELTEC_V3)
            .setRole(role)
            .build()
        val metrics = TelemetryProtos.DeviceMetrics.newBuilder()
            .setBatteryLevel(battery)
            .setVoltage(3.7f + battery / 200f)
            .build()
        val builder = MeshProtos.NodeInfo.newBuilder()
            .setNum(num)
            .setUser(user)
            .setSnr(snr)
            .setLastHeard(lastHeard)
            .setDeviceMetrics(metrics)
            .setHopsAway(hops)
        if (lat != null && lon != null) {
            builder.position = MeshProtos.Position.newBuilder()
                .setLatitudeI((lat * 1e7).toInt())
                .setLongitudeI((lon * 1e7).toInt())
                .setAltitude(250)
                .build()
        }
        return builder.build()
    }

    private fun primaryChannel(): ChannelProtos.Channel =
        ChannelProtos.Channel.newBuilder()
            .setIndex(0)
            .setRole(ChannelProtos.Channel.Role.PRIMARY)
            .setSettings(
                ChannelProtos.ChannelSettings.newBuilder()
                    .setName("LongFast")
                    .setPsk(ByteString.copyFrom(byteArrayOf(1)))
                    .build(),
            )
            .build()

    private fun secondaryChannel(): ChannelProtos.Channel =
        ChannelProtos.Channel.newBuilder()
            .setIndex(1)
            .setRole(ChannelProtos.Channel.Role.SECONDARY)
            .setSettings(
                ChannelProtos.ChannelSettings.newBuilder()
                    .setName("RidgeOps")
                    .setPsk(ByteString.copyFrom(ByteArray(16) { (it + 3).toByte() }))
                    .build(),
            )
            .build()

    private fun deviceConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setDevice(ConfigProtos.Config.DeviceConfig.newBuilder().setRole(deviceRole).build())
            .build()

    private fun positionConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setPosition(ConfigProtos.Config.PositionConfig.newBuilder().setGpsMode(gpsMode).build())
            .build()

    private fun powerConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setPower(ConfigProtos.Config.PowerConfig.newBuilder().setIsPowerSaving(powerSaving).build())
            .build()

    private fun networkConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setNetwork(
                ConfigProtos.Config.NetworkConfig.newBuilder()
                    .setWifiEnabled(wifiEnabled)
                    .setWifiSsid(wifiSsid)
                    .build(),
            )
            .build()

    private fun displayConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setDisplay(ConfigProtos.Config.DisplayConfig.newBuilder().setScreenOnSecs(screenOnSecs).build())
            .build()

    private fun bluetoothConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setBluetooth(
                ConfigProtos.Config.BluetoothConfig.newBuilder()
                    .setEnabled(bluetoothEnabled)
                    .setFixedPin(bluetoothPin)
                    .build(),
            )
            .build()

    private fun loraConfigMessage(): ConfigProtos.Config =
        ConfigProtos.Config.newBuilder()
            .setLora(
                ConfigProtos.Config.LoRaConfig.newBuilder()
                    .setUsePreset(true)
                    .setModemPreset(preset)
                    .setRegion(region)
                    .setHopLimit(hopLimit)
                    .setTxPower(0)
                    .build(),
            )
            .build()

    private suspend fun emit(msg: MeshProtos.FromRadio) {
        incomingChannel.send(MeshCodec.encodeFromRadio(msg))
    }

    private fun fromRadio(block: MeshProtos.FromRadio.Builder.() -> Unit): MeshProtos.FromRadio =
        MeshProtos.FromRadio.newBuilder().apply(block).build()

    private fun nowSec(): Int = (System.currentTimeMillis() / 1000).toInt()

    fun startHeartbeatSimulation() {
        scope.launch {
            while (_state.value == TransportState.CONNECTED) {
                delay(15_000)
            }
        }
    }
}
