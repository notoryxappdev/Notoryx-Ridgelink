package app.ridgelink.firmware

import android.content.Context
import android.hardware.usb.UsbManager
import app.ridgelink.core.firmware.ByteLink
import app.ridgelink.core.firmware.EspFlashSession
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class EspUsbFlasher(private val context: Context) : ByteLink {
    private val usbManager = context.getSystemService(UsbManager::class.java)
    private var port: UsbSerialPort? = null

    suspend fun open(deviceId: Int) = withContext(Dispatchers.IO) {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }
            ?: error("USB radio is not attached")
        if (!usbManager.hasPermission(device)) error("USB permission is required")
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            ?: error("No USB serial driver for this device")
        val connection = usbManager.openDevice(device) ?: error("Could not open USB device")
        val next = driver.ports.first()
        next.open(connection)
        next.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        port = next
        enterBootloader()
    }

    suspend fun flash(image: ByteArray, onProgress: (Int, Int) -> Unit) {
        EspFlashSession(this).flash(image, onProgress = onProgress)
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val serial = port ?: error("USB flash port is closed")
        serial.write(bytes, 2_000)
    }

    override suspend fun read(timeoutMs: Long): ByteArray = withContext(Dispatchers.IO) {
        val serial = port ?: return@withContext ByteArray(0)
        val buf = ByteArray(512)
        val n = serial.read(buf, timeoutMs.toInt().coerceAtLeast(50))
        if (n > 0) buf.copyOf(n) else ByteArray(0)
    }

    fun close() {
        runCatching { port?.close() }
        port = null
    }

    private suspend fun enterBootloader() {
        val serial = port ?: return
        runCatching {
            serial.dtr = false
            serial.rts = true
        }
        delay(100)
        runCatching {
            serial.dtr = true
            serial.rts = false
        }
        delay(50)
        runCatching {
            serial.dtr = false
            serial.rts = false
        }
        delay(50)
    }
}
