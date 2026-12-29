package app.ridgelink.firmware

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
import app.ridgelink.core.firmware.BleOtaProtocol
import app.ridgelink.core.firmware.BleOtaSession
import app.ridgelink.core.firmware.ByteLink
import app.ridgelink.ble.GattSerialQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.util.UUID

@SuppressLint("MissingPermission")
class BleOtaClient(
    private val context: Context,
    private val address: String,
) : ByteLink {
    private val gattOps = GattSerialQueue()
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var connectedWait: CompletableDeferred<Unit>? = null
    private var mtuWait: CompletableDeferred<Int>? = null
    private var servicesWait: CompletableDeferred<Unit>? = null
    private var writeWait: CompletableDeferred<Unit>? = null
    private var descWait: CompletableDeferred<Unit>? = null
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedWait?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
                mtuWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
                servicesWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
                descWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
                writeWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mtuWait?.complete(mtu)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(UUID.fromString(BleOtaProtocol.SERVICE))
                ?: gatt.getService(UUID.fromString(BleOtaProtocol.LEGACY_SERVICE))
            if (service == null) {
                servicesWait?.completeExceptionally(IllegalStateException("BLE OTA service missing"))
                return
            }
            writeChar = service.getCharacteristic(UUID.fromString(BleOtaProtocol.WRITE))
                ?: service.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 }
            notifyChar = service.getCharacteristic(UUID.fromString(BleOtaProtocol.NOTIFY))
                ?: service.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 }
            if (writeChar == null || notifyChar == null) {
                servicesWait?.completeExceptionally(IllegalStateException("BLE OTA characteristics missing"))
                return
            }
            servicesWait?.complete(Unit)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) descWait?.complete(Unit)
            else descWait?.completeExceptionally(IllegalStateException("OTA notify enable failed"))
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) writeWait?.complete(Unit)
            else writeWait?.completeExceptionally(IllegalStateException("OTA write failed $status"))
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            incoming.trySend(characteristic.value ?: ByteArray(0))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value)
        }
    }

    suspend fun connect() {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
            ?: error("Bluetooth is not available")
        val device = adapter.getRemoteDevice(address)
        connectedWait = CompletableDeferred()
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        withTimeout(20_000) { connectedWait?.await() }
        gattOps.run {
            val current = gatt ?: error("OTA GATT is closed")
            mtuWait = CompletableDeferred()
            if (current.requestMtu(517)) {
                withTimeout(8_000) { mtuWait?.await() }
            }
            servicesWait = CompletableDeferred()
            if (!current.discoverServices()) error("OTA service discovery start failed")
            withTimeout(12_000) { servicesWait?.await() }
            val notify = notifyChar ?: error("BLE OTA characteristics missing")
            current.setCharacteristicNotification(notify, true)
            val descriptor = notify.descriptors.firstOrNull() ?: return@run
            repeat(6) { attempt ->
                descWait = CompletableDeferred()
                val started = if (Build.VERSION.SDK_INT >= 33) {
                    current.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    current.writeDescriptor(descriptor)
                }
                if (started) {
                    withTimeout(8_000) { descWait?.await() }
                    return@run
                }
                delay(40L * (attempt + 1))
            }
            error("OTA notify enable start failed")
        }
    }

    suspend fun update(image: ByteArray, sha256Hex: String, onProgress: (Int, Int) -> Unit) {
        BleOtaSession(this).update(image, sha256Hex, onProgress = onProgress)
    }

    override suspend fun write(bytes: ByteArray) {
        gattOps.run {
            val characteristic = writeChar ?: error("OTA write characteristic is closed")
            val current = gatt ?: error("OTA GATT is closed")
            writeWait = CompletableDeferred()
            val started = if (Build.VERSION.SDK_INT >= 33) {
                current.writeCharacteristic(characteristic, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = bytes
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                current.writeCharacteristic(characteristic)
            }
            if (!started) error("OTA write start failed")
            withTimeout(8_000) { writeWait?.await() }
        }
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { incoming.receive() } ?: ByteArray(0)
    }

    fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        incoming.close()
    }
}
