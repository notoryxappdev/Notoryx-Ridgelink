package app.ridgelink.desktop

import app.ridgelink.core.bridge.BridgePair
import app.ridgelink.core.bridge.BridgeStatus
import app.ridgelink.core.bridge.ChannelBridge
import app.ridgelink.core.debug.DebugLog
import app.ridgelink.core.debug.DebugMeta
import app.ridgelink.core.debug.LoggingRadioTransport
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.MessageStatus
import app.ridgelink.core.model.RadioConfigSnapshot
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.model.broadcastNodeNum
import app.ridgelink.core.protocol.MESHTASTIC_TCP_PORT
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.StreamRadioTransport
import app.ridgelink.core.transport.TcpBytePipe
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.meshcore.MeshCoreEvent
import app.ridgelink.meshcore.MeshCoreFrameRedactor
import app.ridgelink.meshcore.MeshCoreSession
import app.ridgelink.meshcore.MeshCoreUsbTransport
import app.ridgelink.meshcore.SampleCompanion
import app.ridgelink.meshtastic.MeshEvent
import app.ridgelink.meshtastic.MeshtasticFrameRedactor
import app.ridgelink.meshtastic.MeshtasticSession
import app.ridgelink.meshtastic.SampleRadio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

const val DESKTOP_APP_VERSION = "0.5.4"

class DesktopController(
    private val scope: CoroutineScope,
    debugDirectory: File = File(System.getProperty("user.home"), ".ridgelink/debug-log"),
) {
    private val firmware = DesktopFirmware()
    private val bridge = ChannelBridge()
    private val debugLog = DebugLog(debugDirectory)

    private val _status = MutableStateFlow(ConnectionStatus())
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()
    private val _meshtasticStatus = MutableStateFlow(ConnectionStatus())
    val meshtasticStatus: StateFlow<ConnectionStatus> = _meshtasticStatus.asStateFlow()
    private val _meshCoreStatus = MutableStateFlow(ConnectionStatus())
    val meshCoreStatus: StateFlow<ConnectionStatus> = _meshCoreStatus.asStateFlow()
    private val _nodes = MutableStateFlow<List<MeshNode>>(emptyList())
    val nodes: StateFlow<List<MeshNode>> = _nodes.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _channels = MutableStateFlow<List<MeshChannel>>(emptyList())
    val channels: StateFlow<List<MeshChannel>> = _channels.asStateFlow()
    private val _config = MutableStateFlow(RadioConfigSnapshot())
    val config: StateFlow<RadioConfigSnapshot> = _config.asStateFlow()
    private val _usbDevices = MutableStateFlow<List<RadioDevice>>(emptyList())
    val usbDevices: StateFlow<List<RadioDevice>> = _usbDevices.asStateFlow()
    private val _bleDevices = MutableStateFlow<List<RadioDevice>>(emptyList())
    val bleDevices: StateFlow<List<RadioDevice>> = _bleDevices.asStateFlow()
    private val _bleMessage = MutableStateFlow(DesktopBle.availability().message)
    val bleMessage: StateFlow<String> = _bleMessage.asStateFlow()
    private val _bridgeStatus = MutableStateFlow(BridgeStatus())
    val bridgeStatus: StateFlow<BridgeStatus> = _bridgeStatus.asStateFlow()
    private val _firmwareState = MutableStateFlow(DesktopFirmwareState())
    val firmwareState: StateFlow<DesktopFirmwareState> = _firmwareState.asStateFlow()
    private val _log = MutableStateFlow("Desktop client ready.")
    val log: StateFlow<String> = _log.asStateFlow()

    private var meshTransport: RadioTransport? = null
    private var coreTransport: RadioTransport? = null
    private var session: MeshtasticSession? = null
    private var meshCore: MeshCoreSession? = null
    private var meshJobs = mutableListOf<Job>()
    private var coreJobs = mutableListOf<Job>()
    private var downloaded: DesktopFirmwareImage? = null
    private var lastUsbPort: String? = null

    fun refreshUsb() {
        _usbDevices.value = SerialSupport.asDevices()
        _log.value = if (_usbDevices.value.isEmpty()) {
            "No USB serial ports found."
        } else {
            "Found ${_usbDevices.value.size} USB serial port(s)."
        }
    }

    fun scanBle() {
        scope.launch {
            val availability = DesktopBle.availability()
            _bleMessage.value = availability.message
            if (!availability.available) {
                _bleDevices.value = emptyList()
                return@launch
            }
            _bleMessage.value = "Scanning for Bluetooth LE radios…"
            val found = withContext(Dispatchers.IO) { DesktopBle.scan() }
            _bleDevices.value = found
            _bleMessage.value = if (found.isEmpty()) {
                "No Meshtastic® or MeshCore BLE radios found."
            } else {
                "Found ${found.size} BLE radio(s)."
            }
        }
    }

    fun connectSampleMeshtastic() {
        scope.launch {
            connectMeshtastic(
                SampleRadio(scope),
                RadioDevice("sample-mesh", "Sample mesh", protocol = RadioProtocol.MESHTASTIC, link = "SAMPLE"),
            )
        }
    }

    fun connectSampleMeshCore() {
        scope.launch {
            connectMeshCore(
                SampleCompanion(),
                RadioDevice("sample-core", "Sample MeshCore", protocol = RadioProtocol.MESHCORE, link = "SAMPLE"),
            )
        }
    }

    fun connectTcp(host: String, port: Int = MESHTASTIC_TCP_PORT) {
        scope.launch {
            val device = RadioDevice(address = "$host:$port", name = "TCP $host", protocol = RadioProtocol.MESHTASTIC, link = "TCP")
            val transport = StreamRadioTransport(TcpBytePipe(host, port, scope), TransportKind.TCP, scope)
            connectMeshtastic(transport, device)
        }
    }

    fun connectUsb(portName: String, protocol: RadioProtocol) {
        scope.launch {
            lastUsbPort = portName
            val device = RadioDevice(portName, portName, protocol = protocol, link = "USB")
            val pipe = SerialBytePipe(portName, scope)
            if (protocol == RadioProtocol.MESHCORE) {
                connectMeshCore(MeshCoreUsbTransport(pipe, scope), device)
            } else {
                connectMeshtastic(StreamRadioTransport(pipe, TransportKind.USB, scope), device)
            }
        }
    }

    fun connectBle(device: RadioDevice) {
        scope.launch {
            val transport = runCatching { DesktopBle.transport(device, scope) }.getOrElse {
                _log.value = it.message ?: "BLE connect failed"
                return@launch
            }
            if (device.protocol == RadioProtocol.MESHCORE) {
                connectMeshCore(transport, device)
            } else {
                connectMeshtastic(transport, device)
            }
        }
    }

    fun disconnectAll() {
        scope.launch {
            debugLog.event("User disconnected radios")
            teardownMeshtastic()
            teardownMeshCore()
            publishCombined("Disconnected")
            publishBridge()
        }
    }

    fun includeDebugMessageText(): Boolean = debugLog.includeMessageText()

    fun setIncludeDebugMessageText(include: Boolean) {
        debugLog.setIncludeMessageText(include)
        debugLog.event(if (include) "Debug export will include message text" else "Debug export will redact message text")
    }

    fun exportDebugZip(target: File) {
        val includeText = debugLog.includeMessageText()
        debugLog.exportZip(target, debugMeta(), includeText, ::redactFrame)
        debugLog.event("Exported local debug zip includeMessageText=$includeText")
        _log.value = "Saved debug log to ${target.absolutePath}. Nothing was uploaded."
    }

    private fun debugMeta(): DebugMeta {
        val models = listOfNotNull(
            _meshtasticStatus.value.hardwareModel,
            _meshCoreStatus.value.hardwareModel,
        ).distinct().joinToString(" / ").ifBlank { null }
        val firmware = listOfNotNull(
            _meshtasticStatus.value.firmwareVersion,
            _meshCoreStatus.value.firmwareVersion,
        ).distinct().joinToString(" / ").ifBlank { null }
        val links = listOfNotNull(
            _meshtasticStatus.value.device?.link,
            _meshCoreStatus.value.device?.link,
        ).distinct().joinToString(" / ").ifBlank { null }
        return DebugMeta(
            appVersion = DESKTOP_APP_VERSION,
            osName = System.getProperty("os.name") ?: "unknown",
            osVersion = System.getProperty("os.version") ?: "unknown",
            deviceModel = System.getProperty("os.arch") ?: "unknown",
            radioModel = models,
            radioFirmware = firmware,
            radioLink = links,
        )
    }

    private fun redactFrame(protocol: String, payload: ByteArray): ByteArray = when (protocol) {
        RadioProtocol.MESHTASTIC.name -> MeshtasticFrameRedactor.redact(payload)
        RadioProtocol.MESHCORE.name -> MeshCoreFrameRedactor.redact(payload)
        else -> payload
    }

    fun sendChannel(channelIndex: Int, text: String, protocol: RadioProtocol) {
        scope.launch {
            if (protocol == RadioProtocol.MESHCORE) {
                val core = meshCore ?: return@launch
                val ack = core.sendChannel(channelIndex, text)
                persistOutgoing(ConversationId.meshCoreChannel(channelIndex), 0, channelIndex, text, ack.toLong(), protocol)
                relayBridge(protocol, channelIndex, senderName(core.myNodeNum.value ?: 0L), text)
            } else {
                val current = session ?: return@launch
                val packetId = current.sendText(broadcastNodeNum(), channelIndex, text)
                persistOutgoing(ConversationId.channel(channelIndex), broadcastNodeNum(), channelIndex, text, packetId, protocol)
                relayBridge(protocol, channelIndex, senderName(current.myNodeNum.value ?: 0L), text)
            }
        }
    }

    fun sendDirect(nodeNum: Long, text: String, protocol: RadioProtocol) {
        scope.launch {
            if (protocol == RadioProtocol.MESHCORE) {
                val core = meshCore ?: return@launch
                val ack = core.sendDirect(nodeNum, text)
                persistOutgoing(ConversationId.meshCoreDirect(nodeNum), nodeNum, 0, text, ack.toLong(), protocol)
            } else {
                val current = session ?: return@launch
                val packetId = current.sendText(nodeNum, 0, text)
                persistOutgoing(ConversationId.direct(nodeNum), nodeNum, 0, text, packetId, protocol)
            }
        }
    }

    fun saveOwner(longName: String, shortName: String) {
        scope.launch { session?.setOwner(longName, shortName) }
    }

    fun saveRadio(region: String, preset: String, hopLimit: Int) {
        scope.launch { session?.setRadio(region, preset, hopLimit) }
    }

    fun saveDeviceRole(role: String) {
        scope.launch { session?.setDeviceRole(role) }
    }

    fun setBridgeEnabled(enabled: Boolean) {
        bridge.setEnabled(enabled)
        publishBridge()
    }

    fun addBridgePair(meshtasticChannel: Int, meshCoreChannel: Int) {
        bridge.setPairs(bridge.pairs + BridgePair(meshtasticChannel, meshCoreChannel))
        publishBridge()
    }

    fun refreshFirmwareBoard() {
        val status = _meshtasticStatus.value
        val usb = lastUsbPort != null || _usbDevices.value.any { it.protocol == RadioProtocol.MESHTASTIC }
        val ble = status.device?.link == "BLE" || status.device?.link == "SAMPLE"
        _firmwareState.value = firmware.detect(status.hardwareModel, status.device?.name, usb, ble)
            .copy(release = _firmwareState.value.release)
    }

    fun checkFirmwareRelease() {
        scope.launch {
            _firmwareState.value = _firmwareState.value.copy(busy = true, message = "Checking official Meshtastic firmware releases…")
            runCatching { withContext(Dispatchers.IO) { firmware.fetchLatest() } }
                .onSuccess { release ->
                    _firmwareState.value = _firmwareState.value.copy(
                        busy = false,
                        release = release,
                        message = "Official release ${release.tag} is available.",
                    )
                }
                .onFailure { error ->
                    _firmwareState.value = _firmwareState.value.copy(busy = false, message = error.message ?: "Could not read GitHub releases")
                }
        }
    }

    fun downloadFirmware() {
        val board = _firmwareState.value.board ?: return
        val method = _firmwareState.value.method
        scope.launch {
            _firmwareState.value = _firmwareState.value.copy(busy = true, message = "Downloading official firmware for ${board.boardId}…")
            runCatching { withContext(Dispatchers.IO) { firmware.download(board, method) } }
                .onSuccess { image ->
                    downloaded = image
                    firmware.saveImage(image)
                    val steps = if (method == app.ridgelink.core.firmware.UpdateMethod.UF2_GUIDANCE) {
                        firmware.uf2Steps(board.boardId, image.fileName)
                    } else {
                        emptyList()
                    }
                    _firmwareState.value = _firmwareState.value.copy(
                        busy = false,
                        release = image.release,
                        fileName = image.fileName,
                        sha256Hex = image.sha256Hex,
                        uf2Steps = steps,
                        message = "Downloaded ${image.fileName} from ${image.release.tag}.",
                    )
                }
                .onFailure { error ->
                    _firmwareState.value = _firmwareState.value.copy(busy = false, message = error.message ?: "Firmware download failed")
                }
        }
    }

    fun installFirmware(confirmed: Boolean) {
        if (!confirmed) {
            _firmwareState.value = _firmwareState.value.copy(message = "Confirm the flashing warning before installing firmware.")
            return
        }
        val image = downloaded ?: run {
            _firmwareState.value = _firmwareState.value.copy(message = "Download the official firmware image first.")
            return
        }
        scope.launch {
            _firmwareState.value = _firmwareState.value.copy(busy = true, progress = 0f, message = "Starting firmware update…")
            runCatching { installInternal(image) }
                .onSuccess { _firmwareState.value = _firmwareState.value.copy(busy = false, progress = 1f, message = it) }
                .onFailure { error ->
                    _firmwareState.value = _firmwareState.value.copy(busy = false, message = error.message ?: "Firmware update failed")
                }
        }
    }

    private suspend fun installInternal(image: DesktopFirmwareImage): String {
        if (_meshtasticStatus.value.device?.link == "SAMPLE") {
            repeat(8) { step ->
                kotlinx.coroutines.delay(60)
                _firmwareState.value = _firmwareState.value.copy(progress = (step + 1) / 8f, message = "Sample update ${(step + 1) * 12}%")
            }
            return "Sample firmware update finished for ${image.board.boardId}."
        }
        return when (_firmwareState.value.method) {
            app.ridgelink.core.firmware.UpdateMethod.USB_ESPTOOL -> {
                val port = lastUsbPort ?: _usbDevices.value.firstOrNull()?.address
                    ?: error("Attach the ESP32 board over USB before flashing.")
                teardownMeshtastic()
                firmware.flashEsp(port, image.bytes) { written, total ->
                    _firmwareState.value = _firmwareState.value.copy(
                        progress = written / total.toFloat(),
                        message = "USB flash $written / $total",
                    )
                }
                "USB flash finished. Reconnect the radio after it reboots."
            }
            app.ridgelink.core.firmware.UpdateMethod.UF2_GUIDANCE -> {
                val file = firmware.saveImage(image)
                "UF2 saved to ${file.absolutePath}. Follow the on-screen steps."
            }
            app.ridgelink.core.firmware.UpdateMethod.BLE_OTA -> {
                session?.rebootIntoBleOta(image.sha256)
                "Radio asked to reboot into BLE OTA. Finish the OTA from the Android client or a native desktop BLE stack if this preview cannot complete it."
            }
            app.ridgelink.core.firmware.UpdateMethod.UNSUPPORTED -> error("This board does not have a supported update path.")
        }
    }

    private suspend fun connectMeshtastic(transport: RadioTransport, device: RadioDevice) {
        teardownMeshtastic()
        val logged = LoggingRadioTransport(transport, RadioProtocol.MESHTASTIC, debugLog)
        debugLog.event("Connecting MESHTASTIC ${device.name} over ${device.link}")
        _meshtasticStatus.value = ConnectionStatus(ConnectionPhase.CONNECTING, device, "Connecting ${device.name}")
        publishCombined("Connecting ${device.name}", device)
        runCatching {
            logged.connect()
            val next = MeshtasticSession(logged, scope)
            meshTransport = logged
            session = next
            observeMeshtastic(next, device)
            next.start()
        }.onFailure { error ->
            debugLog.event("Connection failed MESHTASTIC: ${error.message ?: "Connect failed"}")
            _meshtasticStatus.value = ConnectionStatus(ConnectionPhase.ERROR, device, error.message ?: "Connect failed")
            publishCombined(error.message ?: "Connect failed", device)
        }
    }

    private suspend fun connectMeshCore(transport: RadioTransport, device: RadioDevice) {
        teardownMeshCore()
        val logged = LoggingRadioTransport(transport, RadioProtocol.MESHCORE, debugLog)
        debugLog.event("Connecting MESHCORE ${device.name} over ${device.link}")
        _meshCoreStatus.value = ConnectionStatus(ConnectionPhase.CONNECTING, device, "Connecting ${device.name}")
        publishCombined("Connecting ${device.name}", device)
        runCatching {
            logged.connect()
            val next = MeshCoreSession(logged, scope)
            coreTransport = logged
            meshCore = next
            observeMeshCore(next, device)
            next.start()
        }.onFailure { error ->
            debugLog.event("Connection failed MESHCORE: ${error.message ?: "MeshCore connect failed"}")
            _meshCoreStatus.value = ConnectionStatus(ConnectionPhase.ERROR, device, error.message ?: "MeshCore connect failed")
            publishCombined(error.message ?: "MeshCore connect failed", device)
        }
    }

    private fun observeMeshtastic(session: MeshtasticSession, device: RadioDevice) {
        meshJobs += scope.launch {
            session.ready.collect { ready ->
                if (ready) {
                    _meshtasticStatus.value = ConnectionStatus(
                        phase = ConnectionPhase.CONNECTED,
                        device = device,
                        message = "Meshtastic® radio ready",
                        firmwareVersion = session.metadataFirmware,
                        hardwareModel = session.metadataHardware,
                        myNodeNum = session.myNodeNum.value,
                    )
                    debugLog.event("Connected MESHTASTIC firmware=${session.metadataFirmware ?: "unknown"} hardware=${session.metadataHardware ?: "unknown"}")
                    publishCombined("Meshtastic® radio ready", device)
                    refreshFirmwareBoard()
                    publishBridge()
                }
            }
        }
        meshJobs += scope.launch {
            session.nodes.collect { map ->
                _nodes.value = (_nodes.value.filter { it.protocol != RadioProtocol.MESHTASTIC } + map.values)
                    .filter { it.nodeNum != 0L && it.nodeNum != 0xFFFF_FFFFL }
                    .sortedBy { it.displayName.lowercase() }
            }
        }
        meshJobs += scope.launch {
            session.config.collect { snapshot ->
                _config.value = snapshot
                _channels.value = (_channels.value.filter { it.protocol != RadioProtocol.MESHTASTIC } + snapshot.channels)
                    .sortedWith(compareBy({ it.protocol.name }, { it.index }))
            }
        }
        meshJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshEvent.TextReceived -> {
                        val conversation = if (event.toNode == broadcastNodeNum() || event.toNode == 0L) {
                            ConversationId.channel(event.channelIndex)
                        } else {
                            ConversationId.direct(event.fromNode)
                        }
                        persistIncoming(conversation, event.fromNode, event.toNode, event.channelIndex, event.text, RadioProtocol.MESHTASTIC)
                        if (conversation.kind == app.ridgelink.core.model.ConversationKind.CHANNEL) {
                            relayBridge(RadioProtocol.MESHTASTIC, event.channelIndex, senderName(event.fromNode), event.text)
                        }
                    }
                    is MeshEvent.HandshakeProgress -> _log.value = event.stage
                    is MeshEvent.ProtocolWarning -> _log.value = event.message
                    else -> Unit
                }
            }
        }
    }

    private fun observeMeshCore(session: MeshCoreSession, device: RadioDevice) {
        coreJobs += scope.launch {
            session.ready.collect { ready ->
                if (ready) {
                    _meshCoreStatus.value = ConnectionStatus(
                        phase = ConnectionPhase.CONNECTED,
                        device = device,
                        message = "MeshCore radio ready",
                        firmwareVersion = session.firmwareVersion,
                        hardwareModel = session.hardwareModel,
                        myNodeNum = session.myNodeNum.value,
                    )
                    debugLog.event("Connected MESHCORE firmware=${session.firmwareVersion ?: "unknown"} hardware=${session.hardwareModel ?: "unknown"}")
                    publishCombined("MeshCore radio ready", device)
                    publishBridge()
                }
            }
        }
        coreJobs += scope.launch {
            session.nodes.collect { map ->
                _nodes.value = (_nodes.value.filter { it.protocol != RadioProtocol.MESHCORE } + map.values)
                    .filter { it.nodeNum != 0L && it.nodeNum != 0xFFFF_FFFFL }
                    .sortedBy { it.displayName.lowercase() }
            }
        }
        coreJobs += scope.launch {
            session.channels.collect { list ->
                _channels.value = (_channels.value.filter { it.protocol != RadioProtocol.MESHCORE } + list)
                    .sortedWith(compareBy({ it.protocol.name }, { it.index }))
            }
        }
        coreJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshCoreEvent.TextReceived -> {
                        val conversation = if (event.direct) {
                            ConversationId.meshCoreDirect(event.fromNode)
                        } else {
                            ConversationId.meshCoreChannel(event.channelIndex ?: 0)
                        }
                        persistIncoming(conversation, event.fromNode, 0, event.channelIndex ?: 0, event.text, RadioProtocol.MESHCORE)
                        if (!event.direct) {
                            relayBridge(RadioProtocol.MESHCORE, event.channelIndex ?: 0, senderName(event.fromNode), event.text)
                        }
                    }
                    is MeshCoreEvent.HandshakeProgress -> _log.value = event.stage
                    is MeshCoreEvent.ProtocolWarning -> _log.value = event.message
                    else -> Unit
                }
            }
        }
    }

    private suspend fun relayBridge(source: RadioProtocol, channelIndex: Int, sender: String, text: String) {
        val both = _meshtasticStatus.value.phase == ConnectionPhase.CONNECTED &&
            _meshCoreStatus.value.phase == ConnectionPhase.CONNECTED
        val relay = bridge.onChannelMessage(source, channelIndex, sender, text, both) ?: run {
            publishBridge()
            return
        }
        if (relay.destination == RadioProtocol.MESHCORE) {
            meshCore?.sendChannel(relay.destinationChannel, relay.text)
            persistOutgoing(ConversationId.meshCoreChannel(relay.destinationChannel), 0, relay.destinationChannel, relay.text, 0, RadioProtocol.MESHCORE)
        } else {
            session?.sendText(broadcastNodeNum(), relay.destinationChannel, relay.text)
            persistOutgoing(ConversationId.channel(relay.destinationChannel), broadcastNodeNum(), relay.destinationChannel, relay.text, 0, RadioProtocol.MESHTASTIC)
        }
        publishBridge()
    }

    private suspend fun teardownMeshtastic() {
        meshJobs.forEach { it.cancel() }
        meshJobs.clear()
        runCatching { session?.stop() }
        runCatching { meshTransport?.disconnect() }
        session = null
        meshTransport = null
        _nodes.value = _nodes.value.filter { it.protocol != RadioProtocol.MESHTASTIC }
        _channels.value = _channels.value.filter { it.protocol != RadioProtocol.MESHTASTIC }
        _meshtasticStatus.value = ConnectionStatus()
        _config.value = RadioConfigSnapshot()
    }

    private suspend fun teardownMeshCore() {
        coreJobs.forEach { it.cancel() }
        coreJobs.clear()
        runCatching { meshCore?.stop() }
        runCatching { coreTransport?.disconnect() }
        meshCore = null
        coreTransport = null
        _nodes.value = _nodes.value.filter { it.protocol != RadioProtocol.MESHCORE }
        _channels.value = _channels.value.filter { it.protocol != RadioProtocol.MESHCORE }
        _meshCoreStatus.value = ConnectionStatus()
    }

    private fun persistIncoming(
        conversation: ConversationId,
        from: Long,
        to: Long,
        channel: Int,
        text: String,
        protocol: RadioProtocol,
    ) {
        _messages.value = _messages.value + ChatMessage(
            id = UUID.randomUUID().toString(),
            conversation = conversation,
            fromNode = from,
            toNode = to,
            channelIndex = channel,
            text = text,
            timestampEpochMs = System.currentTimeMillis(),
            outgoing = false,
            status = MessageStatus.RECEIVED,
            protocol = protocol,
        )
    }

    private fun persistOutgoing(
        conversation: ConversationId,
        to: Long,
        channel: Int,
        text: String,
        packetId: Long,
        protocol: RadioProtocol,
    ) {
        _messages.value = _messages.value + ChatMessage(
            id = UUID.randomUUID().toString(),
            conversation = conversation,
            fromNode = 0,
            toNode = to,
            channelIndex = channel,
            text = text,
            timestampEpochMs = System.currentTimeMillis(),
            outgoing = true,
            status = MessageStatus.SENT,
            packetId = packetId,
            protocol = protocol,
        )
    }

    private fun senderName(nodeNum: Long): String =
        _nodes.value.firstOrNull { it.nodeNum == nodeNum }?.displayName ?: nodeNum.toString()

    private fun publishCombined(message: String, device: RadioDevice? = _status.value.device) {
        val mesh = _meshtasticStatus.value
        val core = _meshCoreStatus.value
        val phase = when {
            mesh.phase == ConnectionPhase.CONNECTED || core.phase == ConnectionPhase.CONNECTED -> ConnectionPhase.CONNECTED
            mesh.phase == ConnectionPhase.CONNECTING || core.phase == ConnectionPhase.CONNECTING -> ConnectionPhase.CONNECTING
            mesh.phase == ConnectionPhase.ERROR || core.phase == ConnectionPhase.ERROR -> ConnectionPhase.ERROR
            else -> ConnectionPhase.DISCONNECTED
        }
        _status.value = ConnectionStatus(phase, device, message, mesh.firmwareVersion, mesh.hardwareModel, mesh.myNodeNum)
        _log.value = message
    }

    private fun publishBridge() {
        val both = _meshtasticStatus.value.phase == ConnectionPhase.CONNECTED &&
            _meshCoreStatus.value.phase == ConnectionPhase.CONNECTED
        _bridgeStatus.value = bridge.status(both)
    }
}
