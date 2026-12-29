package app.ridgelink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import app.ridgelink.core.protocol.MeshCoreUuids
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * MeshCore companion BLE UART transport. Writes go to the RX characteristic;
 * radio frames arrive as TX notifications.
 */
@SuppressLint("MissingPermission")
class MeshCoreBleTransport(
    private val context: Context,
    private val address: String,
) : RadioTransport {
    override val kind: TransportKind = TransportKind.BLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()

    private val writeMutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var connectWait: CompletableDeferred<Unit>? = null
    private var writeWait: CompletableDeferred<Unit>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(185)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _state.value = TransportState.FAILED
                connectWait?.completeExceptionally(IllegalStateException("MeshCore BLE disconnected ($status)"))
                incomingChannel.close()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectWait?.completeExceptionally(IllegalStateException("MeshCore service discovery failed"))
                return
            }
            val service = gatt.getService(UUID.fromString(MeshCoreUuids.SERVICE))
            if (service == null) {
                connectWait?.completeExceptionally(IllegalStateException("MeshCore UART service missing"))
                return
            }
            rx = service.getCharacteristic(UUID.fromString(MeshCoreUuids.RX))
            tx = service.getCharacteristic(UUID.fromString(MeshCoreUuids.TX))
            if (rx == null || tx == null) {
                connectWait?.completeExceptionally(IllegalStateException("MeshCore UART characteristics missing"))
                return
            }
            enableTxNotifications(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) connectWait?.complete(Unit)
            else connectWait?.completeExceptionally(IllegalStateException("MeshCore notify enable failed"))
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) writeWait?.complete(Unit)
            else writeWait?.completeExceptionally(IllegalStateException("MeshCore write failed $status"))
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val value = characteristic.value ?: return
            if (characteristic.uuid == UUID.fromString(MeshCoreUuids.TX) && value.isNotEmpty()) {
                incomingChannel.trySend(value)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == UUID.fromString(MeshCoreUuids.TX) && value.isNotEmpty()) {
                incomingChannel.trySend(value)
            }
        }
    }

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
            ?: error("Bluetooth is not available")
        val device = adapter.getRemoteDevice(address)
        connectWait = CompletableDeferred()
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        withTimeout(20_000) { connectWait!!.await() }
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        _state.value = TransportState.DISCONNECTING
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        _state.value = TransportState.IDLE
        incomingChannel.close()
    }

    override suspend fun write(payload: ByteArray) {
        writeMutex.withLock {
            val characteristic = rx ?: error("Not connected")
            val g = gatt ?: error("Not connected")
            writeWait = CompletableDeferred()
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= 33) {
                val status = g.writeCharacteristic(characteristic, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                if (status != BluetoothGatt.GATT_SUCCESS) error("MeshCore write start failed $status")
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                if (!g.writeCharacteristic(characteristic)) error("MeshCore write start failed")
            }
            withTimeout(8_000) { writeWait!!.await() }
        }
    }

    private fun enableTxNotifications(gatt: BluetoothGatt) {
        val characteristic = tx ?: return
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (descriptor == null) {
            connectWait?.complete(Unit)
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }
}
