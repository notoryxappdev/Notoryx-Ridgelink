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
import app.ridgelink.core.protocol.MeshCoreUuids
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
            val uuids = result.scanRecord?.serviceUuids.orEmpty().map { it.uuid.toString().uppercase() }
            val meshCore = uuids.any { it == MeshCoreUuids.SERVICE.uppercase() } ||
                result.device.name?.contains("MeshCore", ignoreCase = true) == true
            val protocol = if (meshCore) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC
            val fallback = if (meshCore) "MeshCore radio" else "Meshtastic® radio"
            val name = result.scanRecord?.deviceName ?: result.device.name ?: fallback
            val device = RadioDevice(
                address = result.device.address,
                name = name,
                rssi = result.rssi,
                protocol = protocol,
                bonded = result.device.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED,
                link = "BLE",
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
            ?.forEach { bonded ->
                val name = bonded.name ?: return@forEach
                val meshCore = name.contains("MeshCore", ignoreCase = true)
                val meshtastic = name.contains("Meshtastic", ignoreCase = true) || name.startsWith("Meshtastic_")
                if (!meshCore && !meshtastic) return@forEach
                found[bonded.address] = RadioDevice(
                    address = bonded.address,
                    name = name,
                    protocol = if (meshCore) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC,
                    bonded = true,
                    link = "BLE",
                )
            }
        _devices.value = found.values.toList()
        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID.fromString(MeshUuids.SERVICE))).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID.fromString(MeshCoreUuids.SERVICE))).build(),
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(filters, settings, callback)
        _scanning.value = true
    }

    fun stop() {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter ?: return
        adapter.bluetoothLeScanner?.stopScan(callback)
        _scanning.value = false
    }
}
