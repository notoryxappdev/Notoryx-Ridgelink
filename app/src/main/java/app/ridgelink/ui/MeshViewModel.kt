package app.ridgelink.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.ridgelink.RidgelinkApp
import app.ridgelink.core.aprs.AprsLicense
import app.ridgelink.core.aprs.AprsPosition
import app.ridgelink.core.bridge.BridgePair
import app.ridgelink.core.bridge.BridgeStatus
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioConfigSnapshot
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.model.TracerouteResult
import app.ridgelink.core.wardrive.WardrivePoint
import app.ridgelink.data.VoiceNoteEntity
import app.ridgelink.field.ReticulumUiState
import app.ridgelink.field.VoiceUiState
import app.ridgelink.field.WardriveUiState
import app.ridgelink.firmware.FirmwareUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class MeshViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RidgelinkApp
    private val radio = app.radio
    private val firmware = app.firmware
    private val field = app.field

    val status: StateFlow<ConnectionStatus> = radio.status
    val meshtasticStatus: StateFlow<ConnectionStatus> = radio.meshtasticStatus
    val meshCoreStatus: StateFlow<ConnectionStatus> = radio.meshCoreStatus
    val bridgeStatus: StateFlow<BridgeStatus> = radio.bridgeStatus
    val firmwareState: StateFlow<FirmwareUiState> = firmware.state
    val reticulum: StateFlow<ReticulumUiState> = field.reticulum
    val wardrive: StateFlow<WardriveUiState> = field.wardrive
    val wardrivePoints: StateFlow<List<WardrivePoint>> = field.wardrivePoints
    val voice: StateFlow<VoiceUiState> = field.voice
    val voiceNotes: StateFlow<List<VoiceNoteEntity>> = field.voiceNotes
    val aprsLicense: StateFlow<AprsLicense> = field.aprsLicense
    val aprsStatus: StateFlow<String> = field.aprsStatus
    val aprsPositions: StateFlow<List<AprsPosition>> = field.aprsPositions
    val devices = radio.scanner.devices
    val scanning = radio.scanner.scanning
    val usbDevices = radio.usbDevices
    val nodes: StateFlow<List<MeshNode>> = radio.nodes
    val messages: StateFlow<List<ChatMessage>> = radio.messages
    val channels: StateFlow<List<MeshChannel>> = radio.channels
    val config: StateFlow<RadioConfigSnapshot> = radio.config
    val unreadCounts = radio.unreadCounts
    val traceroute: StateFlow<TracerouteResult?> = radio.traceroute
    val activeProtocol: StateFlow<RadioProtocol> = radio.activeProtocol

    fun startScan() = radio.startScan()
    fun stopScan() = radio.stopScan()
    fun connect(device: RadioDevice) = radio.connect(device)
    fun connectSample() = radio.connectSample()
    fun connectSampleMeshCore() = radio.connectSampleMeshCore()
    fun connectBothSamples() = radio.connectBothSamples()
    fun injectSampleBridgeTraffic() = radio.injectSampleBridgeTraffic()
    fun connectTcp(host: String) = radio.connectTcp(host)
    fun connectUsb(device: RadioDevice) = radio.connectUsb(device)
    fun refreshUsb() = radio.refreshUsb()
    fun disconnect() = radio.disconnect()
    fun setBridgeEnabled(enabled: Boolean) = radio.setBridgeEnabled(enabled)
    fun setBridgePairs(pairs: List<BridgePair>) = radio.setBridgePairs(pairs)

    fun sendChannel(index: Int, text: String, protocol: RadioProtocol = RadioProtocol.MESHTASTIC) {
        viewModelScope.launch { radio.sendChannel(index, text, protocol) }
    }

    fun sendDirect(nodeNum: Long, text: String, meshCore: Boolean = false) {
        viewModelScope.launch {
            radio.sendDirect(nodeNum, text, if (meshCore) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC)
        }
    }

    fun saveOwner(longName: String, shortName: String) {
        viewModelScope.launch { radio.saveOwner(longName, shortName) }
    }

    fun saveRadio(region: String, preset: String, hopLimit: Int) {
        viewModelScope.launch { radio.saveRadio(region, preset, hopLimit) }
    }

    fun saveChannel(channel: MeshChannel) {
        viewModelScope.launch { radio.saveChannel(channel) }
    }

    fun saveDeviceRole(role: String) { viewModelScope.launch { radio.saveDeviceRole(role) } }
    fun saveGpsMode(mode: String) { viewModelScope.launch { radio.saveGpsMode(mode) } }
    fun savePowerSaving(enabled: Boolean) { viewModelScope.launch { radio.savePowerSaving(enabled) } }
    fun saveNetwork(enabled: Boolean, ssid: String, psk: String) { viewModelScope.launch { radio.saveNetwork(enabled, ssid, psk) } }
    fun saveScreenOnSecs(seconds: Int) { viewModelScope.launch { radio.saveScreenOnSecs(seconds) } }
    fun saveBluetooth(enabled: Boolean, pin: Int) { viewModelScope.launch { radio.saveBluetooth(enabled, pin) } }
    fun saveMqtt(enabled: Boolean) { viewModelScope.launch { radio.saveMqtt(enabled) } }
    fun saveTelemetryInterval(seconds: Int) { viewModelScope.launch { radio.saveTelemetryInterval(seconds) } }
    fun channelShareUrl(): String? = radio.channelShareUrl()
    fun importChannelUrl(url: String) { viewModelScope.launch { radio.importChannelUrl(url) } }
    fun sendSelfAdvert() { viewModelScope.launch { radio.sendSelfAdvert() } }
    fun traceroute(nodeNum: Long) { viewModelScope.launch { radio.traceroute(nodeNum) } }
    fun markRead(key: String) { viewModelScope.launch { radio.markRead(key) } }

    fun refreshFirmwareBoard() = firmware.refreshBoard()
    fun checkFirmwareRelease() = firmware.checkRelease()
    fun downloadFirmware() = firmware.download()
    fun installFirmware(confirmed: Boolean) = firmware.install(confirmed)

    fun connectSampleReticulum() = field.connectSampleReticulum()
    fun connectTcpReticulum(host: String) = field.connectTcpReticulum(host)
    fun disconnectReticulum() = field.disconnectReticulum()
    fun sendLxmf(destinationHex: String, text: String) = field.sendLxmf(destinationHex, text)
    fun startWardrive() = field.startWardrive()
    fun stopWardrive() = field.stopWardrive()
    fun clearWardrive() = field.clearWardrive()
    fun recordAndSendVoice() = field.recordAndSendVoice()
    fun playVoice(note: VoiceNoteEntity) = field.playVoice(note)
    fun saveAprsLicense(callsign: String, confirmed: Boolean) = field.saveLicense(callsign, confirmed)
    fun sendAprsPosition() = field.sendAprsPosition()
    fun sendAprsMessage(to: String, text: String) = field.sendAprsMessage(to, text)

    fun includeDebugMessageText(): Boolean = radio.includeDebugMessageText()
    fun setIncludeDebugMessageText(include: Boolean) = radio.setIncludeDebugMessageText(include)
    fun exportDebugZip() = radio.exportDebugZip()
}
