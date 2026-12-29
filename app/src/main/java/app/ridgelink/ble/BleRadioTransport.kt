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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Meshtastic BLE PhoneAPI transport.
 * Writes ToRadio, drains FromRadio until empty, and treats FromNum notifies as a wake signal.
 * GATT commands run one at a time and wait for the matching callback.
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattOps = GattSerialQueue()
    private val drainMutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var toRadio: BluetoothGattCharacteristic? = null
    private var fromRadio: BluetoothGattCharacteristic? = null
    private var fromNum: BluetoothGattCharacteristic? = null
    private var connectedWait: CompletableDeferred<Unit>? = null
    private var mtuWait: CompletableDeferred<Int>? = null
    private var servicesWait: CompletableDeferred<Unit>? = null
    private var writeWait: CompletableDeferred<Unit>? = null
    private var readWait: CompletableDeferred<ByteArray>? = null
    private var descWait: CompletableDeferred<Unit>? = null
    private var draining = false
    private var redrain = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedWait?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _state.value = TransportState.FAILED
                connectedWait?.completeExceptionally(IllegalStateException("BLE disconnected ($status)"))
                failPending("BLE disconnected ($status)")
                incomingChannel.close()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuWait?.complete(mtu)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                servicesWait?.completeExceptionally(IllegalStateException("Service discovery failed"))
                return
            }
            val service = gatt.getService(UUID.fromString(MeshUuids.SERVICE))
            if (service == null) {
                servicesWait?.completeExceptionally(IllegalStateException("Meshtastic® service missing"))
                return
            }
            toRadio = service.getCharacteristic(UUID.fromString(MeshUuids.TORADIO))
            fromRadio = service.getCharacteristic(UUID.fromString(MeshUuids.FROMRADIO))
            fromNum = service.getCharacteristic(UUID.fromString(MeshUuids.FROMNUM))
            if (toRadio == null || fromRadio == null || fromNum == null) {
                servicesWait?.completeExceptionally(IllegalStateException("Meshtastic® characteristics missing"))
                return
            }
            servicesWait?.complete(Unit)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) descWait?.complete(Unit)
            else descWait?.completeExceptionally(IllegalStateException("Notify enable failed"))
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
        connectedWait = CompletableDeferred()
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        withTimeout(20_000) { connectedWait!!.await() }
        gattOps.run {
            requestMtuAndWait()
            discoverServicesAndWait()
            enableFromNumNotificationsAndWait()
        }
        _state.value = TransportState.CONNECTED
        drain()
    }

    override suspend fun disconnect() {
        _state.value = TransportState.DISCONNECTING
        failPending("BLE disconnected")
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        scope.cancel()
        _state.value = TransportState.IDLE
        incomingChannel.close()
    }

    override suspend fun write(payload: ByteArray) {
        gattOps.run {
            val characteristic = toRadio ?: error("Not connected")
            val g = gatt ?: error("Not connected")
            writeWait = CompletableDeferred()
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val started = if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(characteristic, payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                g.writeCharacteristic(characteristic)
            }
            if (!started) error("Write start failed")
            withTimeout(8_000) { writeWait!!.await() }
        }
        drain()
    }

    private suspend fun requestMtuAndWait() {
        val g = gatt ?: error("Not connected")
        mtuWait = CompletableDeferred()
        if (!g.requestMtu(MeshUuids.REQUESTED_MTU)) return
        withTimeout(8_000) { mtuWait!!.await() }
    }

    private suspend fun discoverServicesAndWait() {
        val g = gatt ?: error("Not connected")
        servicesWait = CompletableDeferred()
        if (!g.discoverServices()) error("Service discovery start failed")
        withTimeout(12_000) { servicesWait!!.await() }
    }

    private suspend fun enableFromNumNotificationsAndWait() {
        val g = gatt ?: error("Not connected")
        val characteristic = fromNum ?: error("Meshtastic® characteristics missing")
        g.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            ?: return
        writeDescriptorAndWait(g, descriptor)
    }

    private suspend fun writeDescriptorAndWait(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor) {
        repeat(6) { attempt ->
            descWait = CompletableDeferred()
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
            if (started) {
                withTimeout(8_000) { descWait!!.await() }
                return
            }
            delay(40L * (attempt + 1))
        }
        error("Notify enable start failed")
    }

    private fun drainAsync() {
        scope.launch { drain() }
    }

    suspend fun drain() {
        drainMutex.withLock {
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
    }

    private suspend fun readFromRadio(): ByteArray = gattOps.run {
        val characteristic = fromRadio ?: return@run ByteArray(0)
        val g = gatt ?: return@run ByteArray(0)
        readWait = CompletableDeferred()
        if (!g.readCharacteristic(characteristic)) return@run ByteArray(0)
        withTimeout(8_000) { readWait!!.await() }
    }

    private fun failPending(message: String) {
        val error = IllegalStateException(message)
        mtuWait?.completeExceptionally(error)
        servicesWait?.completeExceptionally(error)
        writeWait?.completeExceptionally(error)
        readWait?.completeExceptionally(error)
        descWait?.completeExceptionally(error)
    }
}
