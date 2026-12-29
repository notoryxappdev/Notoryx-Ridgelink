package app.ridgelink.field

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import app.ridgelink.RadioController
import app.ridgelink.core.aprs.AprsCodec
import app.ridgelink.core.aprs.AprsLicense
import app.ridgelink.core.aprs.AprsPosition
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.voice.VoiceAssembler
import app.ridgelink.core.voice.VoiceFraming
import app.ridgelink.core.wardrive.WardrivePoint
import app.ridgelink.core.wardrive.WardriveSampler
import app.ridgelink.data.RidgelinkDatabase
import app.ridgelink.data.VoiceNoteEntity
import app.ridgelink.data.WardrivePointEntity
import app.ridgelink.reticulum.ReticulumEvent
import app.ridgelink.reticulum.ReticulumIdentity
import app.ridgelink.reticulum.ReticulumPeer
import app.ridgelink.reticulum.ReticulumSession
import app.ridgelink.reticulum.SampleReticulum
import app.ridgelink.reticulum.TcpReticulumTransport
import app.ridgelink.voice.VoiceIo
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

data class ReticulumUiState(
    val connected: Boolean = false,
    val identityHex: String = "",
    val destinationHex: String = "",
    val peers: List<ReticulumPeer> = emptyList(),
    val status: String = "Reticulum idle",
)

data class WardriveUiState(
    val running: Boolean = false,
    val sessionId: String? = null,
    val lastFix: GeoPoint? = null,
    val message: String = "Wardrive idle",
)

data class VoiceUiState(
    val recording: Boolean = false,
    val message: String = "Voice notes idle",
)

class FieldController(
    private val context: Context,
    private val db: RidgelinkDatabase,
    private val radio: RadioController,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("ridgelink-field", Context.MODE_PRIVATE)
    private val identity = loadOrCreateIdentity()
    private var reticulumSession: ReticulumSession? = null
    private var reticulumJobs = mutableListOf<Job>()
    private var wardriveJob: Job? = null
    private val assembler = VoiceAssembler()

    private val _reticulum = MutableStateFlow(
        ReticulumUiState(identityHex = identity.hashHex, destinationHex = destinationHex()),
    )
    val reticulum: StateFlow<ReticulumUiState> = _reticulum.asStateFlow()
    private val _wardrive = MutableStateFlow(WardriveUiState())
    val wardrive: StateFlow<WardriveUiState> = _wardrive.asStateFlow()
    private val _voice = MutableStateFlow(VoiceUiState())
    val voice: StateFlow<VoiceUiState> = _voice.asStateFlow()
    private val _aprsLicense = MutableStateFlow(loadLicense())
    val aprsLicense: StateFlow<AprsLicense> = _aprsLicense.asStateFlow()
    private val _aprsPositions = MutableStateFlow<List<AprsPosition>>(emptyList())
    val aprsPositions: StateFlow<List<AprsPosition>> = _aprsPositions.asStateFlow()
    private val _aprsStatus = MutableStateFlow(AprsLicense.GATE_TEXT)
    val aprsStatus: StateFlow<String> = _aprsStatus.asStateFlow()

    val wardrivePoints = db.wardrive().observeAll().map { list -> list.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val voiceNotes = db.voiceNotes().observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch {
            radio.messages.collect { messages -> ingestAprs(messages) }
        }
    }

    fun connectSampleReticulum() {
        scope.launch { startReticulum(SampleReticulum()) }
    }

    fun connectTcpReticulum(host: String, port: Int = 4242) {
        scope.launch { startReticulum(TcpReticulumTransport(host.trim(), port, scope)) }
    }

    fun disconnectReticulum() {
        scope.launch {
            reticulumJobs.forEach { it.cancel() }
            reticulumJobs.clear()
            reticulumSession?.stop()
            reticulumSession = null
            _reticulum.value = _reticulum.value.copy(connected = false, peers = emptyList(), status = "Reticulum disconnected")
        }
    }

    fun sendLxmf(destinationHex: String, text: String) {
        val session = reticulumSession ?: return
        val dest = destinationHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        scope.launch {
            session.sendLxmf(dest, "lxmf", text)
            radio.persistExternalMessage(
                conversationKey = "rn:dm:$destinationHex",
                text = text,
                outgoing = true,
                protocol = app.ridgelink.core.model.RadioProtocol.RETICULUM,
            )
        }
    }

    fun saveLicense(callsign: String, confirmed: Boolean) {
        val license = AprsLicense(AprsCodec.normalizeCall(callsign), confirmed)
        prefs.edit().putString("aprs-call", license.callsign).putBoolean("aprs-licensed", license.confirmedLicensed).apply()
        _aprsLicense.value = license
        _aprsStatus.value = if (license.canTransmit) {
            "APRS transmit enabled for ${license.callsign}"
        } else {
            AprsLicense.GATE_TEXT
        }
    }

    fun sendAprsPosition(comment: String = "Ridgelink") {
        val license = _aprsLicense.value
        if (!license.canTransmit) {
            _aprsStatus.value = "APRS transmit blocked until a licensed callsign is confirmed."
            return
        }
        val point = lastLocation() ?: radio.nodes.value.firstOrNull { it.isLocal }?.position
        if (point == null) {
            _aprsStatus.value = "Need a GPS fix or local node position before sending APRS."
            return
        }
        val packet = AprsCodec.encodePosition(license.callsign, point, comment)
        scope.launch {
            radio.sendChannel(0, packet.tnc2)
            _aprsStatus.value = "Sent APRS position ${packet.tnc2}"
        }
    }

    fun sendAprsMessage(to: String, text: String) {
        val license = _aprsLicense.value
        if (!license.canTransmit) {
            _aprsStatus.value = "APRS transmit blocked until a licensed callsign is confirmed."
            return
        }
        val packet = AprsCodec.encodeMessage(license.callsign, to, text)
        scope.launch {
            radio.sendChannel(0, packet.tnc2)
            _aprsStatus.value = "Sent APRS message to $to"
        }
    }

    fun startWardrive() {
        if (wardriveJob != null) return
        val sessionId = UUID.randomUUID().toString()
        _wardrive.value = WardriveUiState(running = true, sessionId = sessionId, message = "Wardrive logging")
        wardriveJob = scope.launch {
            while (true) {
                val fix = lastLocation()
                if (fix != null) {
                    val points = WardriveSampler.snapshot(sessionId, fix, radio.nodes.value, System.currentTimeMillis()) {
                        UUID.randomUUID().toString()
                    }
                    if (points.isNotEmpty()) db.wardrive().upsertAll(points.map { it.toEntity() })
                    _wardrive.value = _wardrive.value.copy(lastFix = fix, message = "Logged ${points.size} heard nodes")
                } else {
                    _wardrive.value = _wardrive.value.copy(message = "Waiting for a GPS fix")
                    seedSampleFixIfNeeded()
                }
                delay(4_000)
            }
        }
    }

    fun stopWardrive() {
        wardriveJob?.cancel()
        wardriveJob = null
        _wardrive.value = _wardrive.value.copy(running = false, message = "Wardrive stopped")
    }

    fun clearWardrive() {
        scope.launch { db.wardrive().clear() }
    }

    fun recordAndSendVoice() {
        if (radio.meshtasticStatus.value.phase != ConnectionPhase.CONNECTED) {
            _voice.value = VoiceUiState(message = "Connect a Meshtastic® radio or sample mesh first.")
            return
        }
        scope.launch {
            _voice.value = VoiceUiState(recording = true, message = "Recording a 2 second voice note…")
            val pcm = runCatching { VoiceIo.recordNote() }.getOrElse {
                toneFallback()
            }
            val adpcm = VoiceIo.encode(pcm)
            val noteId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
            VoiceFraming.split(noteId, adpcm).forEach { fragment ->
                radio.sendBinary(fragment)
                delay(40)
            }
            db.voiceNotes().upsert(
                VoiceNoteEntity(
                    id = "voice-$noteId",
                    fromNode = radio.meshtasticStatus.value.myNodeNum ?: 0L,
                    outgoing = true,
                    timestampEpochMs = System.currentTimeMillis(),
                    sampleRate = VoiceFraming.AIR_RATE,
                    pcm = VoiceIo.pcmToBytes(pcm),
                ),
            )
            _voice.value = VoiceUiState(message = "Sent voice note $noteId")
        }
    }

    fun playVoice(note: VoiceNoteEntity) {
        scope.launch { VoiceIo.play(VoiceIo.bytesToPcm(note.pcm), note.sampleRate) }
    }

    fun onBinary(fromNode: Long, payload: ByteArray) {
        val fragment = VoiceFraming.parse(payload) ?: return
        val joined = assembler.offer(fragment) ?: return
        val pcm = VoiceIo.decodeToPcm(joined)
        scope.launch {
            db.voiceNotes().upsert(
                VoiceNoteEntity(
                    id = "voice-${fragment.noteId}-$fromNode",
                    fromNode = fromNode,
                    outgoing = false,
                    timestampEpochMs = System.currentTimeMillis(),
                    sampleRate = fragment.sampleRate,
                    pcm = VoiceIo.pcmToBytes(pcm),
                ),
            )
            _voice.value = VoiceUiState(message = "Received a voice note")
        }
    }

    private suspend fun startReticulum(transport: app.ridgelink.core.transport.RadioTransport) {
        reticulumJobs.forEach { it.cancel() }
        reticulumJobs.clear()
        reticulumSession?.stop()
        val session = ReticulumSession(transport, identity, scope)
        reticulumSession = session
        reticulumJobs += scope.launch {
            session.peers.collect { peers ->
                _reticulum.value = _reticulum.value.copy(peers = peers, connected = session.ready.value)
            }
        }
        reticulumJobs += scope.launch {
            session.events.collect { event ->
                when (event) {
                    is ReticulumEvent.Status -> _reticulum.value = _reticulum.value.copy(status = event.text, connected = true)
                    is ReticulumEvent.PeerAnnounced -> _reticulum.value = _reticulum.value.copy(
                        status = "Heard ${event.peer.name}",
                        connected = true,
                    )
                    is ReticulumEvent.MessageReceived -> {
                        val from = event.message.sourceHash.joinToString("") { "%02x".format(it) }
                        radio.persistExternalMessage(
                            conversationKey = "rn:dm:$from",
                            text = event.message.content,
                            outgoing = false,
                            protocol = app.ridgelink.core.model.RadioProtocol.RETICULUM,
                        )
                        _reticulum.value = _reticulum.value.copy(status = "LXMF from ${from.take(8)}")
                    }
                }
            }
        }
        runCatching { session.start() }
            .onSuccess { _reticulum.value = _reticulum.value.copy(connected = true, status = "Reticulum connected") }
            .onFailure { _reticulum.value = _reticulum.value.copy(connected = false, status = it.message ?: "Reticulum connect failed") }
    }

    private fun ingestAprs(messages: List<ChatMessage>) {
        val found = messages.mapNotNull { message ->
            val packet = AprsCodec.parseTnc2(message.text) ?: return@mapNotNull null
            AprsCodec.parsePosition(packet)
        }
        if (found.isNotEmpty()) _aprsPositions.value = found.distinctBy { it.raw }
    }

    private fun loadLicense(): AprsLicense = AprsLicense(
        callsign = prefs.getString("aprs-call", "").orEmpty(),
        confirmedLicensed = prefs.getBoolean("aprs-licensed", false),
    )

    private fun loadOrCreateIdentity(): ReticulumIdentity {
        val stored = prefs.getString("rns-id", null)
        if (stored != null) {
            val bytes = stored.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (bytes.size == 128) {
                return ReticulumIdentity(
                    encryptionPrivate = bytes.copyOfRange(0, 32),
                    encryptionPublic = bytes.copyOfRange(32, 64),
                    signingPrivate = bytes.copyOfRange(64, 96),
                    signingPublic = bytes.copyOfRange(96, 128),
                )
            }
        }
        val created = ReticulumIdentity.generate()
        val packed = created.encryptionPrivate + created.encryptionPublic + created.signingPrivate + created.signingPublic
        prefs.edit().putString("rns-id", packed.joinToString("") { "%02x".format(it) }).apply()
        return created
    }

    private fun destinationHex(): String =
        ReticulumIdentity.destinationHash(identity.hash, "lxmf", "delivery").joinToString("") { "%02x".format(it) }

    @SuppressLint("MissingPermission")
    private fun lastLocation(): GeoPoint? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return _wardrive.value.lastFix
        val location: Location? = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
        return location?.let { GeoPoint(it.latitude, it.longitude, it.altitude.toInt()) } ?: _wardrive.value.lastFix
    }

    private fun seedSampleFixIfNeeded() {
        if (_wardrive.value.lastFix == null && radio.isSampleMeshtastic()) {
            _wardrive.value = _wardrive.value.copy(lastFix = GeoPoint(44.9537, -93.0900, 250))
        }
    }

    private fun toneFallback(): ShortArray {
        val rate = VoiceFraming.AIR_RATE
        return ShortArray(rate) { i -> (kotlin.math.sin(i / 8.0) * 8000).toInt().toShort() }
    }
}

private fun WardrivePointEntity.toModel() = WardrivePoint(
    id = id,
    sessionId = sessionId,
    timestampEpochMs = timestampEpochMs,
    observer = GeoPoint(latitude, longitude),
    nodeNum = nodeNum,
    nodeName = nodeName,
    protocol = runCatching { app.ridgelink.core.model.RadioProtocol.valueOf(protocol) }.getOrDefault(app.ridgelink.core.model.RadioProtocol.MESHTASTIC),
    snr = snr,
    rssi = rssi,
    hopsAway = hopsAway,
)

private fun WardrivePoint.toEntity() = WardrivePointEntity(
    id = id,
    sessionId = sessionId,
    timestampEpochMs = timestampEpochMs,
    latitude = observer.latitude,
    longitude = observer.longitude,
    nodeNum = nodeNum,
    nodeName = nodeName,
    protocol = protocol.name,
    snr = snr,
    rssi = rssi,
    hopsAway = hopsAway,
)
