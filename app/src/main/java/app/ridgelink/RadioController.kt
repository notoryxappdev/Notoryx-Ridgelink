package app.ridgelink

import android.content.Context
import android.os.Build
import app.ridgelink.ble.BleRadioTransport
import app.ridgelink.core.debug.DebugLog
import app.ridgelink.core.debug.DebugMeta
import app.ridgelink.core.debug.LoggingRadioTransport
import app.ridgelink.ble.BleScanner
import app.ridgelink.ble.MeshCoreBleTransport
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MessageStatus
import app.ridgelink.core.model.RadioConfigSnapshot
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.bridge.BridgePair
import app.ridgelink.core.bridge.BridgeStatus
import app.ridgelink.core.bridge.ChannelBridge
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.model.TracerouteResult
import app.ridgelink.core.model.broadcastNodeNum
import app.ridgelink.core.protocol.MESHTASTIC_TCP_PORT
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.StreamRadioTransport
import app.ridgelink.core.transport.TcpBytePipe
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import app.ridgelink.data.ConversationReadEntity
import app.ridgelink.data.RidgelinkDatabase
import app.ridgelink.data.toEntity
import app.ridgelink.data.toModel
import app.ridgelink.meshcore.MeshCoreEvent
import app.ridgelink.meshcore.MeshCoreFrameRedactor
import app.ridgelink.meshcore.MeshCoreSession
import app.ridgelink.meshcore.MeshCoreUsbTransport
import app.ridgelink.meshcore.SampleCompanion
import app.ridgelink.meshtastic.MeshEvent
import app.ridgelink.meshtastic.MeshtasticFrameRedactor
import app.ridgelink.meshtastic.MeshtasticSession
import app.ridgelink.meshtastic.SampleRadio
import app.ridgelink.usb.UsbSerialSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class RadioController(
    private val context: Context,
    private val db: RidgelinkDatabase,
    private val scope: CoroutineScope,
    private val debugLog: DebugLog,
) {
    val scanner = BleScanner(context)
    val usb = UsbSerialSupport(context)
    private val _status = MutableStateFlow(ConnectionStatus())
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    val nodes = db.nodes().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val messages = db.messages().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val channels = db.channels().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val unreadCounts = combine(messages, db.reads().observeAll()) { msgs, reads ->
        val lastRead = reads.associate { it.conversationKey to it.lastReadEpochMs }
        msgs.filter { !it.outgoing && it.timestampEpochMs > (lastRead[it.conversation.key] ?: 0L) }
            .groupingBy { it.conversation.key }
            .eachCount()
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val _config = MutableStateFlow(RadioConfigSnapshot())
    val config: StateFlow<RadioConfigSnapshot> = _config.asStateFlow()
    private val _traceroute = MutableStateFlow<TracerouteResult?>(null)
    val traceroute: StateFlow<TracerouteResult?> = _traceroute.asStateFlow()
    private val _usbDevices = MutableStateFlow<List<RadioDevice>>(emptyList())
    val usbDevices: StateFlow<List<RadioDevice>> = _usbDevices.asStateFlow()
    private val _activeProtocol = MutableStateFlow(RadioProtocol.MESHTASTIC)
    val activeProtocol: StateFlow<RadioProtocol> = _activeProtocol.asStateFlow()
    private val _meshtasticStatus = MutableStateFlow(ConnectionStatus())
    val meshtasticStatus: StateFlow<ConnectionStatus> = _meshtasticStatus.asStateFlow()
    private val _meshCoreStatus = MutableStateFlow(ConnectionStatus())
    val meshCoreStatus: StateFlow<ConnectionStatus> = _meshCoreStatus.asStateFlow()
    private val bridge = ChannelBridge()
    private val _bridgeStatus = MutableStateFlow(BridgeStatus())
    val bridgeStatus: StateFlow<BridgeStatus> = _bridgeStatus.asStateFlow()

    private var transport: RadioTransport? = null
    private var meshCoreTransport: RadioTransport? = null
    private var session: MeshtasticSession? = null
    private var meshCore: MeshCoreSession? = null
    private var sessionJobs = mutableListOf<Job>()
    private var meshCoreJobs = mutableListOf<Job>()
    private var reconnectJob: Job? = null
    private var meshCoreReconnectJob: Job? = null
    private var wantedDevice: RadioDevice? = null
    private var wantedMeshCore: RadioDevice? = null
    private var sampleRadio: SampleRadio? = null
    private var sampleCompanion: SampleCompanion? = null
    private var sampleMode = false
    private var userDisconnect = false
    private var notifySeq = 100

    fun refreshUsb() {
        _usbDevices.value = usb.devices()
    }

    fun startScan() {
        _status.value = _status.value.copy(phase = ConnectionPhase.SCANNING, message = "Scanning for Meshtastic® and MeshCore radios")
        scanner.start()
    }

    fun stopScan() {
        scanner.stop()
        if (_status.value.phase == ConnectionPhase.SCANNING) {
            _status.value = ConnectionStatus()
        }
    }

    fun connect(device: RadioDevice) {
        userDisconnect = false
        sampleMode = device.link == "SAMPLE" || sampleMode
        if (device.protocol == RadioProtocol.MESHCORE) wantedMeshCore = device else wantedDevice = device
        scope.launch { connectInternal(device) }
    }

    fun connectSample() {
        connect(RadioDevice("sample", "Sample mesh", protocol = RadioProtocol.MESHTASTIC, link = "SAMPLE"))
    }

    fun connectSampleMeshCore() {
        connect(RadioDevice("sample-meshcore", "Sample MeshCore", protocol = RadioProtocol.MESHCORE, link = "SAMPLE"))
    }

    fun connectBothSamples() {
        userDisconnect = false
        sampleMode = true
        scope.launch {
            connectInternal(RadioDevice("sample", "Sample mesh", protocol = RadioProtocol.MESHTASTIC, link = "SAMPLE"))
            connectInternal(RadioDevice("sample-meshcore", "Sample MeshCore", protocol = RadioProtocol.MESHCORE, link = "SAMPLE"))
        }
    }

    fun injectSampleBridgeTraffic() {
        scope.launch {
            sampleRadio?.injectChannelText("Sample bridge check from West 7th")
            sampleCompanion?.injectChannelText(0, "Sample bridge check from Hilltop")
        }
    }

    var onBinary: ((Long, ByteArray) -> Unit)? = null

    fun meshtasticDevice(): RadioDevice? = wantedDevice
    fun meshCoreDevice(): RadioDevice? = wantedMeshCore
    fun isSampleMeshtastic(): Boolean = wantedDevice?.link == "SAMPLE"
    fun usbMeshtasticId(): Int? = wantedDevice?.takeIf { it.link == "USB" }?.address?.toIntOrNull()

    fun setBridgeEnabled(enabled: Boolean) {
        bridge.setEnabled(enabled)
        publishBridge()
    }

    fun setBridgePairs(pairs: List<BridgePair>) {
        bridge.setPairs(pairs)
        publishBridge()
    }

    fun connectTcp(host: String, port: Int = MESHTASTIC_TCP_PORT) {
        connect(
            RadioDevice(
                address = host.trim(),
                name = "TCP $host:$port",
                protocol = RadioProtocol.MESHTASTIC,
                link = "TCP:$port",
            ),
        )
    }

    fun connectUsb(device: RadioDevice) {
        usb.requestPermission(device.address.toInt())
        connect(device.copy(link = "USB"))
    }

    fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        meshCoreReconnectJob?.cancel()
        debugLog.event("User disconnected radios")
        scope.launch { teardown("Disconnected") }
    }

    suspend fun sendChannel(channelIndex: Int, text: String, protocol: RadioProtocol = _activeProtocol.value) {
        if (protocol == RadioProtocol.MESHCORE) {
            val core = meshCore ?: return
            val ack = core.sendChannel(channelIndex, text)
            persistOutgoing(ConversationId.meshCoreChannel(channelIndex), 0, channelIndex, text, ack.toLong(), RadioProtocol.MESHCORE)
            return
        }
        val session = session ?: return
        val packetId = session.sendText(broadcastNodeNum(), channelIndex, text)
        persistOutgoing(ConversationId.channel(channelIndex), broadcastNodeNum(), channelIndex, text, packetId, RadioProtocol.MESHTASTIC)
    }

    suspend fun sendBinary(payload: ByteArray, channelIndex: Int = 0) {
        session?.sendBinary(broadcastNodeNum(), channelIndex, payload)
    }

    suspend fun persistExternalMessage(
        conversationKey: String,
        text: String,
        outgoing: Boolean,
        protocol: RadioProtocol,
    ) {
        db.messages().upsert(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                conversation = ConversationId(
                    kind = app.ridgelink.core.model.ConversationKind.DIRECT,
                    key = conversationKey,
                ),
                fromNode = 0,
                toNode = 0,
                channelIndex = 0,
                text = text,
                timestampEpochMs = System.currentTimeMillis(),
                outgoing = outgoing,
                status = if (outgoing) MessageStatus.SENT else MessageStatus.RECEIVED,
                protocol = protocol,
            ).toEntity(),
        )
    }

    suspend fun sendDirect(nodeNum: Long, text: String, protocol: RadioProtocol = _activeProtocol.value) {
        if (protocol == RadioProtocol.MESHCORE) {
            val core = meshCore ?: return
            val ack = core.sendDirect(nodeNum, text)
            persistOutgoing(ConversationId.meshCoreDirect(nodeNum), nodeNum, 0, text, ack.toLong(), RadioProtocol.MESHCORE)
            return
        }
        val session = session ?: return
        val packetId = session.sendText(nodeNum, 0, text)
        persistOutgoing(ConversationId.direct(nodeNum), nodeNum, 0, text, packetId, RadioProtocol.MESHTASTIC)
    }

    suspend fun saveOwner(longName: String, shortName: String) {
        session?.setOwner(longName, shortName)
    }

    suspend fun saveRadio(region: String, preset: String, hopLimit: Int) {
        session?.setRadio(region, preset, hopLimit)
    }

    suspend fun saveChannel(channel: MeshChannel) {
        if (channel.protocol == RadioProtocol.MESHCORE) {
            val secret = if (channel.psk.size == 16) channel.psk else channel.psk.copyOf(16)
            meshCore?.setChannel(channel.index, channel.name, secret)
        } else {
            session?.setChannel(channel)
        }
        db.channels().upsert(channel.toEntity(channel.protocol))
    }

    suspend fun rebootIntoBleOta(sha256: ByteArray) {
        session?.rebootIntoBleOta(sha256)
    }

    suspend fun releaseMeshtasticForUpdate() {
        reconnectJob?.cancel()
        teardownMeshtastic()
        publishCombined("Meshtastic® radio released for firmware update", wantedMeshCore)
        publishBridge()
    }

    suspend fun saveDeviceRole(role: String) = session?.setDeviceRole(role)
    suspend fun saveGpsMode(mode: String) = session?.setGpsMode(mode)
    suspend fun savePowerSaving(enabled: Boolean) = session?.setPowerSaving(enabled)
    suspend fun saveNetwork(enabled: Boolean, ssid: String, psk: String) = session?.setNetwork(enabled, ssid, psk)
    suspend fun saveScreenOnSecs(seconds: Int) = session?.setScreenOnSecs(seconds)
    suspend fun saveBluetooth(enabled: Boolean, pin: Int) = session?.setBluetooth(enabled, pin)
    suspend fun saveMqtt(enabled: Boolean) = session?.setMqttEnabled(enabled)
    suspend fun saveTelemetryInterval(seconds: Int) = session?.setTelemetryInterval(seconds)
    fun channelShareUrl(): String? = session?.channelShareUrl()
    suspend fun importChannelUrl(url: String) = session?.importChannelUrl(url)
    suspend fun sendSelfAdvert() = meshCore?.sendSelfAdvert()

    suspend fun traceroute(nodeNum: Long) {
        _traceroute.value = null
        session?.sendTraceroute(nodeNum)
    }

    suspend fun markRead(conversationKey: String) {
        db.reads().upsert(ConversationReadEntity(conversationKey, System.currentTimeMillis()))
    }

    private suspend fun connectInternal(device: RadioDevice) {
        scanner.stop()
        _activeProtocol.value = device.protocol
        if (device.protocol == RadioProtocol.MESHCORE) {
            wantedMeshCore = device
            teardownMeshCore()
        } else {
            wantedDevice = device
            teardownMeshtastic()
        }
        publishCombined("Connecting to ${device.name}", device)
        RadioLinkService.start(context, "Connecting to ${device.name}")
        try {
            db.nodes().clearProtocol(device.protocol.name)
            db.channels().clearProtocol(device.protocol.name)
            debugLog.event("Connecting ${device.protocol} ${device.name} over ${device.link}")
            val nextTransport = openTransport(device)
            nextTransport.connect()
            if (device.protocol == RadioProtocol.MESHCORE) {
                meshCoreTransport = nextTransport
                val next = MeshCoreSession(nextTransport, scope)
                meshCore = next
                _meshCoreStatus.value = ConnectionStatus(ConnectionPhase.HANDSHAKING, device, "Starting MeshCore session")
                observeMeshCore(next)
                next.start()
            } else {
                transport = nextTransport
                val next = MeshtasticSession(nextTransport, scope)
                session = next
                _meshtasticStatus.value = ConnectionStatus(ConnectionPhase.HANDSHAKING, device, "Reading radio config")
                observeSession(next)
                next.start()
            }
            watchTransport(nextTransport, device)
            publishCombined("Connecting to ${device.name}", device)
        } catch (t: Throwable) {
            debugLog.event("Connection failed ${device.protocol}: ${t.message ?: "Connection failed"}")
            val failed = ConnectionStatus(ConnectionPhase.ERROR, device, t.message ?: "Connection failed")
            if (device.protocol == RadioProtocol.MESHCORE) _meshCoreStatus.value = failed else _meshtasticStatus.value = failed
            _status.value = failed
            scheduleReconnect(device.protocol)
        }
    }

    private fun openTransport(device: RadioDevice): RadioTransport {
        val sample = device.link == "SAMPLE"
        val inner = when {
            sample && device.protocol == RadioProtocol.MESHCORE -> SampleCompanion().also { sampleCompanion = it }
            sample -> SampleRadio(scope).also { sampleRadio = it }
            device.link.startsWith("TCP") -> {
                val port = device.link.substringAfter("TCP:", MESHTASTIC_TCP_PORT.toString()).toIntOrNull() ?: MESHTASTIC_TCP_PORT
                StreamRadioTransport(TcpBytePipe(device.address, port, scope), TransportKind.TCP, scope)
            }
            device.link == "USB" && device.protocol == RadioProtocol.MESHCORE ->
                MeshCoreUsbTransport(usb.openPipe(device.address.toInt(), scope), scope)
            device.link == "USB" ->
                StreamRadioTransport(usb.openPipe(device.address.toInt(), scope), TransportKind.USB, scope)
            device.protocol == RadioProtocol.MESHCORE -> MeshCoreBleTransport(context, device.address)
            else -> BleRadioTransport(context, device.address)
        }
        return LoggingRadioTransport(inner, device.protocol, debugLog)
    }

    fun includeDebugMessageText(): Boolean = debugLog.includeMessageText()

    fun setIncludeDebugMessageText(include: Boolean) {
        debugLog.setIncludeMessageText(include)
        debugLog.event(if (include) "Debug export will include message text" else "Debug export will redact message text")
    }

    fun exportDebugZip(): File {
        val includeText = debugLog.includeMessageText()
        val dir = File(context.cacheDir, "debug-export").apply { mkdirs() }
        val zip = File(dir, "ridgelink-debug-${System.currentTimeMillis()}.zip")
        debugLog.exportZip(zip, debugMeta(), includeText, ::redactFrame)
        debugLog.event("Exported local debug zip includeMessageText=$includeText")
        return zip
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
            appVersion = BuildConfig.VERSION_NAME,
            osName = "Android",
            osVersion = Build.VERSION.RELEASE ?: "unknown",
            deviceModel = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" "),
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

    private fun observeSession(session: MeshtasticSession) {
        sessionJobs += scope.launch {
            session.nodes.collect { map ->
                db.nodes().upsertAll(map.values.map { it.toEntity() })
            }
        }
        sessionJobs += scope.launch {
            session.config.collect { snapshot ->
                _config.value = snapshot
                snapshot.channels.forEach { db.channels().upsert(it.toEntity(RadioProtocol.MESHTASTIC)) }
            }
        }
        sessionJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshEvent.HandshakeComplete -> markConnected(RadioProtocol.MESHTASTIC, session.metadataFirmware, session.metadataHardware, event.myNodeNum)
                    is MeshEvent.HandshakeProgress -> {
                        _meshtasticStatus.value = _meshtasticStatus.value.copy(phase = ConnectionPhase.HANDSHAKING, message = event.stage)
                        publishCombined(event.stage, wantedDevice)
                    }
                    is MeshEvent.TextReceived -> persistIncoming(event)
                    is MeshEvent.BinaryReceived -> onBinary?.invoke(event.fromNode, event.payload)
                    is MeshEvent.DeliveryUpdated -> handleDelivery(event.packetId, event.success)
                    is MeshEvent.TracerouteUpdated -> _traceroute.value = event.result
                    is MeshEvent.RadioRebooted -> {
                        publishCombined(event.reason, wantedDevice)
                        scheduleReconnect(RadioProtocol.MESHTASTIC)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun observeMeshCore(session: MeshCoreSession) {
        meshCoreJobs += scope.launch {
            session.nodes.collect { map ->
                db.nodes().upsertAll(map.values.map { it.toEntity() })
            }
        }
        meshCoreJobs += scope.launch {
            session.channels.collect { list ->
                list.forEach { db.channels().upsert(it.toEntity(RadioProtocol.MESHCORE)) }
                if (sessionReadyMeshtastic().not()) {
                    _config.value = _config.value.copy(channels = list, ownerLongName = session.selfName)
                }
            }
        }
        meshCoreJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshCoreEvent.HandshakeComplete -> markConnected(RadioProtocol.MESHCORE, session.firmwareVersion, session.hardwareModel, event.myNodeNum)
                    is MeshCoreEvent.HandshakeProgress -> {
                        _meshCoreStatus.value = _meshCoreStatus.value.copy(phase = ConnectionPhase.HANDSHAKING, message = event.stage)
                        publishCombined(event.stage, wantedMeshCore)
                    }
                    is MeshCoreEvent.TextReceived -> persistMeshCoreIncoming(event)
                    is MeshCoreEvent.DeliveryUpdated -> handleDelivery(event.ackHash.toLong() and 0xFFFF_FFFFL, event.success)
                    is MeshCoreEvent.AdvertHeard -> {
                        _status.value = _status.value.copy(message = "Heard a MeshCore advert")
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun markConnected(protocol: RadioProtocol, firmware: String?, hardware: String?, myNodeNum: Long) {
        val device = if (protocol == RadioProtocol.MESHCORE) wantedMeshCore else wantedDevice
        val connected = ConnectionStatus(
            phase = ConnectionPhase.CONNECTED,
            device = device,
            message = "Connected",
            firmwareVersion = firmware,
            hardwareModel = hardware,
            myNodeNum = myNodeNum,
        )
        if (protocol == RadioProtocol.MESHCORE) _meshCoreStatus.value = connected else _meshtasticStatus.value = connected
        debugLog.event("Connected $protocol firmware=${firmware ?: "unknown"} hardware=${hardware ?: "unknown"}")
        publishCombined("Connected", device)
        publishBridge()
        RadioLinkService.start(context, _status.value.message)
    }

    private suspend fun handleDelivery(packetId: Long, success: Boolean) {
        val existing = db.messages().findByPacketId(packetId) ?: run {
            db.messages().updateStatus(packetId, if (success) MessageStatus.DELIVERED.name else MessageStatus.FAILED.name)
            return
        }
        if (success) {
            db.messages().updateStatus(packetId, MessageStatus.DELIVERED.name)
            return
        }
        if (existing.retryCount >= 3) {
            db.messages().updateStatus(packetId, MessageStatus.FAILED.name)
            return
        }
        val nextRetry = existing.retryCount + 1
        db.messages().updateRetry(existing.id, MessageStatus.RETRYING.name, nextRetry, packetId)
        val resentId = resend(existing.toModel(), nextRetry)
        if (resentId != null) {
            db.messages().updateRetry(existing.id, MessageStatus.RETRYING.name, nextRetry, resentId)
        } else {
            db.messages().updateStatus(packetId, MessageStatus.FAILED.name)
        }
    }

    private suspend fun resend(message: ChatMessage, attempt: Int): Long? {
        return runCatching {
            if (message.protocol == RadioProtocol.MESHCORE) {
                if (message.conversation.key.startsWith("mc:ch:")) {
                    meshCore?.sendChannel(message.channelIndex, message.text)?.toLong()
                } else {
                    meshCore?.sendDirect(message.toNode, message.text, attempt)?.toLong()
                }
            } else if (message.conversation.key.startsWith("ch:")) {
                session?.sendText(broadcastNodeNum(), message.channelIndex, message.text)
            } else {
                session?.sendText(message.toNode, 0, message.text)
            }
        }.getOrNull()
    }

    private fun watchTransport(transport: RadioTransport, device: RadioDevice) {
        val jobs = if (device.protocol == RadioProtocol.MESHCORE) meshCoreJobs else sessionJobs
        jobs += scope.launch {
            transport.state.collect { state ->
                if (state == TransportState.FAILED && !userDisconnect) {
                    publishCombined("Radio link lost, reconnecting", device)
                    scheduleReconnect(device.protocol)
                }
            }
        }
    }

    private fun scheduleReconnect(protocol: RadioProtocol = _activeProtocol.value) {
        if (userDisconnect) return
        val device = if (protocol == RadioProtocol.MESHCORE) wantedMeshCore else wantedDevice
        device ?: return
        val job = if (protocol == RadioProtocol.MESHCORE) meshCoreReconnectJob else reconnectJob
        job?.cancel()
        val next = scope.launch {
            var delayMs = 1_000L
            repeat(6) {
                delay(delayMs)
                if (userDisconnect) return@launch
                publishCombined("Reconnecting to ${device.name}", device)
                runCatching { connectInternal(device) }
                val ready = if (protocol == RadioProtocol.MESHCORE) meshCore?.ready?.value == true else session?.ready?.value == true
                if (ready) return@launch
                delayMs = (delayMs * 2).coerceAtMost(16_000L)
            }
        }
        if (protocol == RadioProtocol.MESHCORE) meshCoreReconnectJob = next else reconnectJob = next
    }

    private suspend fun persistIncoming(event: MeshEvent.TextReceived) {
        val my = session?.myNodeNum?.value
        val outgoing = my != null && event.fromNode == my
        val conversation = if (event.toNode == broadcastNodeNum()) {
            ConversationId.channel(event.channelIndex)
        } else {
            val peer = if (outgoing) event.toNode else event.fromNode
            ConversationId.direct(peer)
        }
        val timestamp = (event.rxTimeEpochSec ?: (System.currentTimeMillis() / 1000)) * 1000
        db.messages().upsert(
            ChatMessage(
                id = "pkt-${event.packetId}-${event.fromNode}",
                conversation = conversation,
                fromNode = event.fromNode,
                toNode = event.toNode,
                channelIndex = event.channelIndex,
                text = event.text,
                timestampEpochMs = timestamp,
                outgoing = outgoing,
                status = if (outgoing) MessageStatus.SENT else MessageStatus.RECEIVED,
                snr = event.snr,
                packetId = event.packetId,
            ).toEntity(),
        )
        if (!outgoing) {
            notifyIncoming(conversation.key, event.text)
            if (event.toNode == broadcastNodeNum()) {
                relayBridge(RadioProtocol.MESHTASTIC, event.channelIndex, event.fromNode, event.text)
            }
        }
    }

    private suspend fun persistMeshCoreIncoming(event: MeshCoreEvent.TextReceived) {
        val conversation = if (event.direct) {
            ConversationId.meshCoreDirect(event.fromNode)
        } else {
            ConversationId.meshCoreChannel(event.channelIndex ?: 0)
        }
        db.messages().upsert(
            ChatMessage(
                id = "mc-${event.timestampEpochSec}-${event.fromNode}-${event.text.hashCode()}",
                conversation = conversation,
                fromNode = event.fromNode,
                toNode = if (event.direct) meshCore?.myNodeNum?.value ?: 0L else 0L,
                channelIndex = event.channelIndex ?: 0,
                text = event.text,
                timestampEpochMs = event.timestampEpochSec * 1000,
                outgoing = false,
                status = MessageStatus.RECEIVED,
                snr = event.snr,
                protocol = RadioProtocol.MESHCORE,
            ).toEntity(),
        )
        notifyIncoming(conversation.key, event.text)
        if (!event.direct) {
            relayBridge(RadioProtocol.MESHCORE, event.channelIndex ?: 0, event.fromNode, event.text)
        }
    }

    private fun relayBridge(source: RadioProtocol, channelIndex: Int, fromNode: Long, text: String) {
        val sender = nodes.value.firstOrNull { it.nodeNum == fromNode && it.protocol == source }?.displayName
            ?: if (source == RadioProtocol.MESHCORE) "MeshCore" else "Radio"
        val both = session?.ready?.value == true && meshCore?.ready?.value == true
        val relay = bridge.onChannelMessage(source, channelIndex, sender, text, both) ?: run {
            publishBridge()
            return
        }
        publishBridge()
        scope.launch {
            runCatching { sendChannel(relay.destinationChannel, relay.text, relay.destination) }
        }
    }

    private fun bothConnected(): Boolean =
        _meshtasticStatus.value.phase == ConnectionPhase.CONNECTED &&
            _meshCoreStatus.value.phase == ConnectionPhase.CONNECTED

    private fun publishBridge() {
        _bridgeStatus.value = bridge.status(bothConnected())
    }

    private fun publishCombined(message: String, device: RadioDevice?) {
        val meshReady = _meshtasticStatus.value.phase == ConnectionPhase.CONNECTED
        val coreReady = _meshCoreStatus.value.phase == ConnectionPhase.CONNECTED
        val phase = when {
            meshReady || coreReady -> ConnectionPhase.CONNECTED
            else -> _status.value.phase.takeIf { it != ConnectionPhase.DISCONNECTED } ?: ConnectionPhase.CONNECTING
        }
        val summary = when {
            meshReady && coreReady -> "Connected · Meshtastic® and MeshCore"
            meshReady -> "Connected · Meshtastic®"
            coreReady -> "Connected · MeshCore"
            else -> message
        }
        _status.value = ConnectionStatus(
            phase = if (meshReady || coreReady) ConnectionPhase.CONNECTED else phase,
            device = device ?: _status.value.device,
            message = summary,
            firmwareVersion = _meshtasticStatus.value.firmwareVersion ?: _meshCoreStatus.value.firmwareVersion,
            hardwareModel = _meshtasticStatus.value.hardwareModel ?: _meshCoreStatus.value.hardwareModel,
            myNodeNum = _meshtasticStatus.value.myNodeNum ?: _meshCoreStatus.value.myNodeNum,
        )
    }

    private suspend fun persistOutgoing(
        conversation: ConversationId,
        toNode: Long,
        channelIndex: Int,
        text: String,
        packetId: Long,
        protocol: RadioProtocol,
    ) {
        val my = if (protocol == RadioProtocol.MESHCORE) {
            meshCore?.myNodeNum?.value ?: 0L
        } else {
            session?.myNodeNum?.value ?: 0L
        }
        db.messages().upsert(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                conversation = conversation,
                fromNode = my,
                toNode = toNode,
                channelIndex = channelIndex,
                text = text,
                timestampEpochMs = System.currentTimeMillis(),
                outgoing = true,
                status = MessageStatus.SENT,
                packetId = packetId,
                protocol = protocol,
            ).toEntity(),
        )
    }

    private fun notifyIncoming(conversationKey: String, text: String) {
        notifySeq += 1
        RadioLinkService.notifyMessage(context, "Ridgelink · $conversationKey", text, notifySeq)
    }

    private suspend fun teardownMeshtastic() {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        runCatching { session?.stop() }
        runCatching { transport?.disconnect() }
        session = null
        transport = null
        sampleRadio = null
        _meshtasticStatus.value = ConnectionStatus()
    }

    private suspend fun teardownMeshCore() {
        meshCoreJobs.forEach { it.cancel() }
        meshCoreJobs.clear()
        runCatching { meshCore?.stop() }
        runCatching { meshCoreTransport?.disconnect() }
        meshCore = null
        meshCoreTransport = null
        sampleCompanion = null
        _meshCoreStatus.value = ConnectionStatus()
    }

    private fun sessionReadyMeshtastic(): Boolean =
        _meshtasticStatus.value.phase == ConnectionPhase.CONNECTED || session?.ready?.value == true

    private suspend fun teardown(message: String?) {
        teardownMeshtastic()
        teardownMeshCore()
        publishBridge()
        if (message != null) {
            RadioLinkService.stop(context)
            _status.value = ConnectionStatus(message = message)
        }
    }
}
