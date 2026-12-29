package app.ridgelink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.protocol.MeshUuids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

@SuppressLint("MissingPermission")
class BleScanner(private val context: Context) {
    private val _devices = MutableStateFlow<List<RadioDevice>>(emptyList())
    val devices: StateFlow<List<RadioDevice>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val found = linkedMapOf<String, RadioDevice>()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: "Meshtastic® radio"
            val device = RadioDevice(
                address = result.device.address,
                name = name,
                rssi = result.rssi,
                protocol = RadioProtocol.MESHTASTIC,
                bonded = result.device.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED,
            )
            found[device.address] = device
            _devices.value = found.values.sortedByDescending { it.rssi ?: Int.MIN_VALUE }
        }
    }

    fun start() {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter ?: return
        val scanner = adapter.bluetoothLeScanner ?: return
        found.clear()
        adapter.bondedDevices
            ?.filter { it.name?.contains("Meshtastic", ignoreCase = true) == true || it.name?.startsWith("Meshtastic_") == true }
            ?.forEach { bonded ->
                found[bonded.address] = RadioDevice(
                    address = bonded.address,
                    name = bonded.name ?: bonded.address,
                    protocol = RadioProtocol.MESHTASTIC,
                    bonded = true,
                )
            }
        _devices.value = found.values.toList()
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(UUID.fromString(MeshUuids.SERVICE)))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, callback)
        _scanning.value = true
    }

    fun stop() {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter ?: return
        adapter.bluetoothLeScanner?.stopScan(callback)
        _scanning.value = false
    }
}
