package app.ridgelink

import android.content.Context
import app.ridgelink.ble.BleRadioTransport
import app.ridgelink.ble.BleScanner
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MessageStatus
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.broadcastNodeNum
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportState
import app.ridgelink.data.RidgelinkDatabase
import app.ridgelink.data.toEntity
import app.ridgelink.data.toModel
import app.ridgelink.meshtastic.MeshEvent
import app.ridgelink.meshtastic.MeshtasticSession
import app.ridgelink.meshtastic.SampleRadio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val _status = MutableStateFlow(ConnectionStatus())
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    val nodes = db.nodes().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val messages = db.messages().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val channels = db.channels().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _config = MutableStateFlow(app.ridgelink.core.model.RadioConfigSnapshot())
    val config: StateFlow<app.ridgelink.core.model.RadioConfigSnapshot> = _config.asStateFlow()

    private var transport: RadioTransport? = null
    private var session: MeshtasticSession? = null
    private var sessionJobs = mutableListOf<Job>()
    private var reconnectJob: Job? = null
    private var wantedDevice: RadioDevice? = null
    private var sampleMode = false
    private var userDisconnect = false

    fun startScan() {
        _status.value = _status.value.copy(phase = ConnectionPhase.SCANNING, message = "Scanning for Meshtastic® radios")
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
        sampleMode = false
        wantedDevice = device
        scope.launch { connectInternal(device, sample = false) }
    }

    fun connectSample() {
        userDisconnect = false
        sampleMode = true
        wantedDevice = RadioDevice(address = "sample", name = "Sample mesh", protocol = app.ridgelink.core.model.RadioProtocol.MESHTASTIC)
        scope.launch { connectInternal(wantedDevice!!, sample = true) }
    }

    fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        scope.launch { teardown("Disconnected") }
    }

    suspend fun sendChannel(channelIndex: Int, text: String) {
        val session = session ?: return
        val packetId = session.sendText(broadcastNodeNum(), channelIndex, text)
        persistOutgoing(
            conversation = ConversationId.channel(channelIndex),
            toNode = broadcastNodeNum(),
            channelIndex = channelIndex,
            text = text,
            packetId = packetId,
        )
    }

    suspend fun sendDirect(nodeNum: Long, text: String) {
        val session = session ?: return
        val packetId = session.sendText(nodeNum, 0, text)
        persistOutgoing(
            conversation = ConversationId.direct(nodeNum),
            toNode = nodeNum,
            channelIndex = 0,
            text = text,
            packetId = packetId,
        )
    }

    suspend fun saveOwner(longName: String, shortName: String) {
        session?.setOwner(longName, shortName)
    }

    suspend fun saveRadio(region: String, preset: String, hopLimit: Int) {
        session?.setRadio(region, preset, hopLimit)
    }

    suspend fun saveChannel(channel: MeshChannel) {
        session?.setChannel(channel)
        db.channels().upsert(channel.toEntity())
    }

    private suspend fun connectInternal(device: RadioDevice, sample: Boolean) {
        teardown(null)
        scanner.stop()
        _status.value = ConnectionStatus(
            phase = ConnectionPhase.CONNECTING,
            device = device,
            message = "Connecting to ${device.name}",
        )
        try {
            val nextTransport: RadioTransport = if (sample) {
                SampleRadio(scope)
            } else {
                BleRadioTransport(context, device.address)
            }
            transport = nextTransport
            nextTransport.connect()
            val nextSession = MeshtasticSession(nextTransport, scope)
            session = nextSession
            _status.value = _status.value.copy(phase = ConnectionPhase.HANDSHAKING, message = "Reading radio config")
            observeSession(nextSession)
            nextSession.start()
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

    private fun observeSession(session: MeshtasticSession) {
        sessionJobs += scope.launch {
            session.nodes.collect { map ->
                db.nodes().upsertAll(map.values.map { it.toEntity() })
            }
        }
        sessionJobs += scope.launch {
            session.config.collect { snapshot ->
                _config.value = snapshot
                snapshot.channels.forEach { db.channels().upsert(it.toEntity()) }
            }
        }
        sessionJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is MeshEvent.HandshakeComplete -> {
                        _status.value = _status.value.copy(
                            phase = ConnectionPhase.CONNECTED,
                            message = "Connected",
                            firmwareVersion = session.metadataFirmware,
                            hardwareModel = session.metadataHardware,
                            myNodeNum = event.myNodeNum,
                        )
                    }
                    is MeshEvent.HandshakeProgress -> {
                        _status.value = _status.value.copy(
                            phase = ConnectionPhase.HANDSHAKING,
                            message = event.stage,
                        )
                    }
                    is MeshEvent.TextReceived -> persistIncoming(event)
                    is MeshEvent.DeliveryUpdated -> {
                        db.messages().updateStatus(
                            event.packetId,
                            if (event.success) MessageStatus.DELIVERED.name else MessageStatus.FAILED.name,
                        )
                    }
                    is MeshEvent.RadioRebooted -> {
                        _status.value = _status.value.copy(
                            phase = ConnectionPhase.RECONNECTING,
                            message = event.reason,
                        )
                        scheduleReconnect()
                    }
                    else -> Unit
                }
            }
        }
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
                runCatching { connectInternal(device, sampleMode) }
                if (_status.value.phase == ConnectionPhase.CONNECTED || session?.ready?.value == true) return@launch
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
    }

    private suspend fun persistOutgoing(
        conversation: ConversationId,
        toNode: Long,
        channelIndex: Int,
        text: String,
        packetId: Long,
    ) {
        val my = session?.myNodeNum?.value ?: 0L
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
            ).toEntity(),
        )
    }

    private suspend fun teardown(message: String?) {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        runCatching { session?.stop() }
        runCatching { transport?.disconnect() }
        session = null
        transport = null
        if (message != null) {
            _status.value = ConnectionStatus(message = message)
        }
    }
}
