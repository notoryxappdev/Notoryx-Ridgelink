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
import app.ridgelink.core.protocol.MeshUuids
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
 * Meshtastic BLE PhoneAPI transport.
 * Writes ToRadio, drains FromRadio until empty, and treats FromNum notifies as a wake signal.
 */
@SuppressLint("MissingPermission")
class BleRadioTransport(
    private val context: Context,
    private val address: String,
) : RadioTransport {
    override val kind: TransportKind = TransportKind.BLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()

    private val opMutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var toRadio: BluetoothGattCharacteristic? = null
    private var fromRadio: BluetoothGattCharacteristic? = null
    private var fromNum: BluetoothGattCharacteristic? = null
    private var connectWait: CompletableDeferred<Unit>? = null
    private var mtuWait: CompletableDeferred<Int>? = null
    private var writeWait: CompletableDeferred<Unit>? = null
    private var readWait: CompletableDeferred<ByteArray>? = null
    private var descWait: CompletableDeferred<Unit>? = null
    private var draining = false
    private var redrain = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(MeshUuids.REQUESTED_MTU)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _state.value = TransportState.FAILED
                connectWait?.completeExceptionally(IllegalStateException("BLE disconnected ($status)"))
                incomingChannel.close()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuWait?.complete(mtu)
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectWait?.completeExceptionally(IllegalStateException("Service discovery failed"))
                return
            }
            val service = gatt.getService(UUID.fromString(MeshUuids.SERVICE))
            if (service == null) {
                connectWait?.completeExceptionally(IllegalStateException("Meshtastic® service missing"))
                return
            }
            toRadio = service.getCharacteristic(UUID.fromString(MeshUuids.TORADIO))
            fromRadio = service.getCharacteristic(UUID.fromString(MeshUuids.FROMRADIO))
            fromNum = service.getCharacteristic(UUID.fromString(MeshUuids.FROMNUM))
            if (toRadio == null || fromRadio == null || fromNum == null) {
                connectWait?.completeExceptionally(IllegalStateException("Meshtastic® characteristics missing"))
                return
            }
            enableFromNumNotifications(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                descWait?.complete(Unit)
                connectWait?.complete(Unit)
            } else {
                descWait?.completeExceptionally(IllegalStateException("Notify enable failed"))
                connectWait?.completeExceptionally(IllegalStateException("Notify enable failed"))
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) writeWait?.complete(Unit)
            else writeWait?.completeExceptionally(IllegalStateException("Write failed $status"))
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            val value = characteristic.value ?: ByteArray(0)
            if (status == BluetoothGatt.GATT_SUCCESS) readWait?.complete(value)
            else readWait?.completeExceptionally(IllegalStateException("Read failed $status"))
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) readWait?.complete(value)
            else readWait?.completeExceptionally(IllegalStateException("Read failed $status"))
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == UUID.fromString(MeshUuids.FROMNUM)) {
                drainAsync()
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == UUID.fromString(MeshUuids.FROMNUM)) {
                drainAsync()
            }
        }
    }

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager.adapter ?: error("Bluetooth is not available")
        val device = adapter.getRemoteDevice(address)
        connectWait = CompletableDeferred()
        mtuWait = CompletableDeferred()
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        withTimeout(20_000) { connectWait!!.await() }
        _state.value = TransportState.CONNECTED
        drain()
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
        opMutex.withLock {
            val characteristic = toRadio ?: error("Not connected")
            val g = gatt ?: error("Not connected")
            writeWait = CompletableDeferred()
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= 33) {
                val status = g.writeCharacteristic(characteristic, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                if (status != BluetoothGatt.GATT_SUCCESS) error("Write start failed $status")
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                if (!g.writeCharacteristic(characteristic)) error("Write start failed")
            }
            withTimeout(8_000) { writeWait!!.await() }
        }
        drain()
    }

    private fun enableFromNumNotifications(gatt: BluetoothGatt) {
        val characteristic = fromNum ?: return
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (descriptor == null) {
            connectWait?.complete(Unit)
            return
        }
        descWait = CompletableDeferred()
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun drainAsync() {
        val g = gatt ?: return
        g.let {
            // Drain is launched from GATT callbacks; the session collector is already running.
            Thread {
                kotlinx.coroutines.runBlocking { drain() }
            }.start()
        }
    }

    suspend fun drain() {
        if (draining) {
            redrain = true
            return
        }
        draining = true
        try {
            do {
                redrain = false
                while (true) {
                    val bytes = readFromRadio()
                    if (bytes.isEmpty()) break
                    incomingChannel.send(bytes)
                }
            } while (redrain)
        } finally {
            draining = false
        }
    }

    private suspend fun readFromRadio(): ByteArray = opMutex.withLock {
        val characteristic = fromRadio ?: return ByteArray(0)
        val g = gatt ?: return ByteArray(0)
        readWait = CompletableDeferred()
        if (!g.readCharacteristic(characteristic)) return ByteArray(0)
        withTimeout(8_000) { readWait!!.await() }
    }
}
