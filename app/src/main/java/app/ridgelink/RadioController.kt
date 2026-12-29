package app.ridgelink

import android.content.Context
import app.ridgelink.ble.BleRadioTransport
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
import app.ridgelink.meshcore.MeshCoreSession
import app.ridgelink.meshcore.MeshCoreUsbTransport
import app.ridgelink.meshcore.SampleCompanion
import app.ridgelink.meshtastic.MeshEvent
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
import java.util.UUID

class RadioController(
    private val context: Context,
    private val db: RidgelinkDatabase,
    private val scope: CoroutineScope,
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

    private var transport: RadioTransport? = null
    private var session: MeshtasticSession? = null
    private var meshCore: MeshCoreSession? = null
    private var sessionJobs = mutableListOf<Job>()
    private var reconnectJob: Job? = null
    private var wantedDevice: RadioDevice? = null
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
        sampleMode = device.link == "SAMPLE"
        wantedDevice = device
        scope.launch { connectInternal(device) }
    }

    fun connectSample() {
        connect(RadioDevice("sample", "Sample mesh", protocol = RadioProtocol.MESHTASTIC, link = "SAMPLE"))
    }

    fun connectSampleMeshCore() {
        connect(RadioDevice("sample-meshcore", "Sample MeshCore", protocol = RadioProtocol.MESHCORE, link = "SAMPLE"))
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
        scope.launch { teardown("Disconnected") }
    }

    suspend fun sendChannel(channelIndex: Int, text: String) {
        if (_activeProtocol.value == RadioProtocol.MESHCORE) {
            val core = meshCore ?: return
            val ack = core.sendChannel(channelIndex, text)
            persistOutgoing(ConversationId.meshCoreChannel(channelIndex), 0, channelIndex, text, ack.toLong(), RadioProtocol.MESHCORE)
            return
        }
        val session = session ?: return
        val packetId = session.sendText(broadcastNodeNum(), channelIndex, text)
        persistOutgoing(ConversationId.channel(channelIndex), broadcastNodeNum(), channelIndex, text, packetId, RadioProtocol.MESHTASTIC)
    }

    suspend fun sendDirect(nodeNum: Long, text: String) {
        if (_activeProtocol.value == RadioProtocol.MESHCORE) {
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
        if (_activeProtocol.value == RadioProtocol.MESHCORE) {
            val secret = if (channel.psk.size == 16) channel.psk else channel.psk.copyOf(16)
            meshCore?.setChannel(channel.index, channel.name, secret)
        } else {
            session?.setChannel(channel)
        }
        db.channels().upsert(channel.toEntity(_activeProtocol.value))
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
        teardown(null)
        scanner.stop()
        _activeProtocol.value = device.protocol
        _status.value = ConnectionStatus(
            phase = ConnectionPhase.CONNECTING,
            device = device,
            message = "Connecting to ${device.name}",
        )
        RadioLinkService.start(context, "Connecting to ${device.name}")
        try {
            db.nodes().clear()
            db.channels().clear()
            val nextTransport = openTransport(device)
            transport = nextTransport
            nextTransport.connect()
            if (device.protocol == RadioProtocol.MESHCORE) {
                val next = MeshCoreSession(nextTransport, scope)
                meshCore = next
                _status.value = _status.value.copy(phase = ConnectionPhase.HANDSHAKING, message = "Starting MeshCore session")
                observeMeshCore(next)
                next.start()
            } else {
                val next = MeshtasticSession(nextTransport, scope)
                session = next
                _status.value = _status.value.copy(phase = ConnectionPhase.HANDSHAKING, message = "Reading radio config")
                observeSession(next)
                next.start()
            }
            watchTransport(nextTransport, device)
        } catch (t: Throwable) {
            _status.value = ConnectionStatus(
                phase = ConnectionPhase.ERROR,
                device = device,
                message = t.message ?: "Connection failed",
            )
            scheduleReconnect()
        }
    }

    private fun openTransport(device: RadioDevice): RadioTransport {
        val sample = device.link == "SAMPLE"
        return when {
            sample && device.protocol == RadioProtocol.MESHCORE -> SampleCompanion()
            sample -> SampleRadio(scope)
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
                    is MeshEvent.HandshakeComplete -> markConnected(session.metadataFirmware, session.metadataHardware, event.myNodeNum)
                    is MeshEvent.HandshakeProgress -> {
                        _status.value = _status.value.copy(phase = ConnectionPhase.HANDSHAKING, message = event.stage)
                    }
                    is MeshEvent.TextReceived -> persistIncoming(event)
                    is MeshEvent.DeliveryUpdated -> handleDelivery(event.packetId, event.success)
                    is MeshEvent.TracerouteUpdated -> _traceroute.value = event.result
                    is MeshEvent.RadioRebooted -> {
                        _status.value = _status.value.copy(phase = ConnectionPhase.RECONNECTING, message = event.reason)
                        scheduleReconnect()
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun observeMeshCore(session: MeshCoreSession) {
        sessionJobs += scope.launch {
            session.nodes.collect { map ->
                db.nodes().upsertAll(map.values.map { it.toEntity() })
            }
        }
        sessionJobs += scope.launch {
            session.channels.collect { list ->
                list.forEach { db.channels().upsert(it.toEntity(RadioProtocol.MESHCORE)) }
                _config.value = _config.value.copy(channels = list, ownerLongName = session.selfName)
            }
        }
        sessionJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshCoreEvent.HandshakeComplete -> markConnected(session.firmwareVersion, session.hardwareModel, event.myNodeNum)
                    is MeshCoreEvent.HandshakeProgress -> {
                        _status.value = _status.value.copy(phase = ConnectionPhase.HANDSHAKING, message = event.stage)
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

    private fun markConnected(firmware: String?, hardware: String?, myNodeNum: Long) {
        _status.value = _status.value.copy(
            phase = ConnectionPhase.CONNECTED,
            message = "Connected",
            firmwareVersion = firmware,
            hardwareModel = hardware,
            myNodeNum = myNodeNum,
        )
        RadioLinkService.start(context, "Connected to ${_status.value.device?.name ?: "radio"}")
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
                meshCore?.sendDirect(message.toNode, message.text, attempt)?.toLong()
            } else if (message.conversation.key.startsWith("ch:")) {
                session?.sendText(broadcastNodeNum(), message.channelIndex, message.text)
            } else {
                session?.sendText(message.toNode, 0, message.text)
            }
        }.getOrNull()
    }

    private fun watchTransport(transport: RadioTransport, device: RadioDevice) {
        sessionJobs += scope.launch {
            transport.state.collect { state ->
                if (state == TransportState.FAILED && !userDisconnect) {
                    _status.value = ConnectionStatus(
                        phase = ConnectionPhase.RECONNECTING,
                        device = device,
                        message = "Radio link lost, reconnecting",
                    )
                    scheduleReconnect()
                }
            }
        }
    }

    private fun scheduleReconnect() {
        if (userDisconnect) return
        val device = wantedDevice ?: return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var delayMs = 1_000L
            repeat(6) {
                delay(delayMs)
                if (userDisconnect) return@launch
                _status.value = _status.value.copy(
                    phase = ConnectionPhase.RECONNECTING,
                    message = "Reconnecting to ${device.name}",
                )
                runCatching { connectInternal(device) }
                if (_status.value.phase == ConnectionPhase.CONNECTED || session?.ready?.value == true || meshCore?.ready?.value == true) {
                    return@launch
                }
                delayMs = (delayMs * 2).coerceAtMost(16_000L)
            }
        }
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
        if (!outgoing) notifyIncoming(conversation.key, event.text)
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
    }

    private suspend fun persistOutgoing(
        conversation: ConversationId,
        toNode: Long,
        channelIndex: Int,
        text: String,
        packetId: Long,
        protocol: RadioProtocol,
    ) {
        val my = session?.myNodeNum?.value ?: meshCore?.myNodeNum?.value ?: 0L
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

    private suspend fun teardown(message: String?) {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        runCatching { session?.stop() }
        runCatching { meshCore?.stop() }
        runCatching { transport?.disconnect() }
        session = null
        meshCore = null
        transport = null
        if (message != null) {
            RadioLinkService.stop(context)
            _status.value = ConnectionStatus(message = message)
        }
    }
}
