package app.ridgelink.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.ridgelink.RidgelinkApp
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioConfigSnapshot
import app.ridgelink.core.model.RadioDevice
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MeshViewModel(application: Application) : AndroidViewModel(application) {
    private val radio = (application as RidgelinkApp).radio

    val status: StateFlow<ConnectionStatus> = radio.status
    val devices = radio.scanner.devices
    val scanning = radio.scanner.scanning
    val nodes: StateFlow<List<MeshNode>> = radio.nodes
    val messages: StateFlow<List<ChatMessage>> = radio.messages
    val channels: StateFlow<List<MeshChannel>> = radio.channels
    val config: StateFlow<RadioConfigSnapshot> = radio.config

    fun startScan() = radio.startScan()
    fun stopScan() = radio.stopScan()
    fun connect(device: RadioDevice) = radio.connect(device)
    fun connectSample() = radio.connectSample()
    fun disconnect() = radio.disconnect()

    fun sendChannel(index: Int, text: String) {
        viewModelScope.launch { radio.sendChannel(index, text) }
    }

    fun sendDirect(nodeNum: Long, text: String) {
        viewModelScope.launch { radio.sendDirect(nodeNum, text) }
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
}
