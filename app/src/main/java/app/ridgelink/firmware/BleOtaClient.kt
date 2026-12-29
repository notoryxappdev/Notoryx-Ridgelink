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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import java.util.UUID

@SuppressLint("MissingPermission")
class BleOtaClient(
    private val context: Context,
    private val address: String,
) : ByteLink {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var connectWait: CompletableDeferred<Unit>? = null
    private var writeWait: CompletableDeferred<Unit>? = null
    private var descWait: CompletableDeferred<Unit>? = null
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(517)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectWait?.completeExceptionally(IllegalStateException("OTA BLE disconnected ($status)"))
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(UUID.fromString(BleOtaProtocol.SERVICE))
                ?: gatt.getService(UUID.fromString(BleOtaProtocol.LEGACY_SERVICE))
            if (service == null) {
                connectWait?.completeExceptionally(IllegalStateException("BLE OTA service missing"))
                return
            }
            writeChar = service.getCharacteristic(UUID.fromString(BleOtaProtocol.WRITE))
                ?: service.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 }
            val notify = service.getCharacteristic(UUID.fromString(BleOtaProtocol.NOTIFY))
                ?: service.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 }
            if (writeChar == null || notify == null) {
                connectWait?.completeExceptionally(IllegalStateException("BLE OTA characteristics missing"))
                return
            }
            gatt.setCharacteristicNotification(notify, true)
            val descriptor = notify.descriptors.firstOrNull()
            if (descriptor == null) {
                connectWait?.complete(Unit)
            } else {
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
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) connectWait?.complete(Unit)
            else connectWait?.completeExceptionally(IllegalStateException("OTA notify enable failed"))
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
        connectWait = CompletableDeferred()
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        withTimeout(20_000) { connectWait?.await() }
    }

    suspend fun update(image: ByteArray, sha256Hex: String, onProgress: (Int, Int) -> Unit) {
        BleOtaSession(this).update(image, sha256Hex, onProgress = onProgress)
    }

    override suspend fun write(bytes: ByteArray) {
        val characteristic = writeChar ?: error("OTA write characteristic is closed")
        val current = gatt ?: error("OTA GATT is closed")
        writeWait = CompletableDeferred()
        if (Build.VERSION.SDK_INT >= 33) {
            current.writeCharacteristic(characteristic, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = bytes
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            current.writeCharacteristic(characteristic)
        }
        withTimeout(8_000) { writeWait?.await() }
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
