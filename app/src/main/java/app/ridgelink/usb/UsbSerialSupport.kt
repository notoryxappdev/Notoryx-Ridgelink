package app.ridgelink.usb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.transport.BytePipe
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UsbSerialSupport(private val context: Context) {
    private val usbManager = context.getSystemService(UsbManager::class.java)

    fun devices(): List<RadioDevice> {
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        return drivers.map { driver ->
            val device = driver.device
            val name = device.productName?.takeIf { it.isNotBlank() } ?: device.deviceName
            val protocol = if (name.contains("MeshCore", ignoreCase = true)) {
                RadioProtocol.MESHCORE
            } else {
                RadioProtocol.MESHTASTIC
            }
            RadioDevice(
                address = device.deviceId.toString(),
                name = name,
                protocol = protocol,
                link = "USB",
            )
        }
    }

    fun requestPermission(deviceId: Int) {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return
        if (usbManager.hasPermission(device)) return
        val intent = PendingIntent.getBroadcast(
            context,
            deviceId,
            Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        usbManager.requestPermission(device, intent)
    }

    fun hasPermission(deviceId: Int): Boolean {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return false
        return usbManager.hasPermission(device)
    }

    fun openPipe(deviceId: Int, scope: CoroutineScope): BytePipe = UsbSerialBytePipe(usbManager, deviceId, scope)

    companion object {
        const val ACTION_USB_PERMISSION = "app.ridgelink.USB_PERMISSION"
    }
}

class UsbSerialBytePipe(
    private val usbManager: UsbManager,
    private val deviceId: Int,
    private val scope: CoroutineScope,
) : BytePipe {
    private var port: UsbSerialPort? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }
            ?: error("USB radio is not attached")
        if (!usbManager.hasPermission(device)) error("USB permission is required")
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            ?: error("No USB serial driver for this device")
        val connection = usbManager.openDevice(device) ?: error("Could not open USB device")
        val next = driver.ports.first()
        next.open(connection)
        next.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        runCatching { next.dtr = true }
        runCatching { next.rts = true }
        port = next
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        runCatching { port?.close() }
        port = null
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val serial = port ?: error("USB serial port is closed")
        serial.write(bytes, 2_000)
    }

    override fun startReader(onBytes: (ByteArray) -> Unit, onClosed: () -> Unit): Job =
        scope.launch(Dispatchers.IO) {
            val serial = port ?: return@launch
            val buf = ByteArray(512)
            try {
                while (true) {
                    val n = serial.read(buf, 250)
                    if (n > 0) onBytes(buf.copyOf(n))
                }
            } catch (_: Exception) {
            } finally {
                onClosed()
            }
        }
}

fun UsbDevice.label(): String = productName ?: deviceName
