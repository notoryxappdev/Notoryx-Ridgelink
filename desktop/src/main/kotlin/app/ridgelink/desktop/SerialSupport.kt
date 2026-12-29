package app.ridgelink.desktop

import app.ridgelink.core.firmware.ByteLink
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.transport.BytePipe
import com.fazecast.jSerialComm.SerialPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SerialPortInfo(
    val systemName: String,
    val description: String,
    val protocol: RadioProtocol,
)

object SerialSupport {
    fun listPorts(): List<SerialPortInfo> =
        SerialPort.getCommPorts().map { port ->
            val haystack = "${port.systemPortName} ${port.descriptivePortName} ${port.portDescription}".lowercase()
            val protocol = if (haystack.contains("meshcore") || haystack.contains("companion")) {
                RadioProtocol.MESHCORE
            } else {
                RadioProtocol.MESHTASTIC
            }
            SerialPortInfo(
                systemName = port.systemPortName,
                description = port.descriptivePortName.ifBlank { port.systemPortName },
                protocol = protocol,
            )
        }

    fun asDevices(): List<RadioDevice> = listPorts().map { port ->
        RadioDevice(
            address = port.systemName,
            name = port.description,
            protocol = port.protocol,
            link = "USB",
        )
    }
}

class SerialBytePipe(
    private val portName: String,
    private val scope: CoroutineScope,
    private val baud: Int = 115_200,
) : BytePipe {
    private var port: SerialPort? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        val next = SerialPort.getCommPort(portName)
        next.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        next.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 0)
        if (!next.openPort()) error("Could not open serial port $portName")
        port = next
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        runCatching { port?.closePort() }
        port = null
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val serial = port ?: error("Serial port $portName is closed")
        val written = serial.writeBytes(bytes, bytes.size)
        if (written < bytes.size) error("Short serial write on $portName")
    }

    override fun startReader(onBytes: (ByteArray) -> Unit, onClosed: () -> Unit): Job =
        scope.launch(Dispatchers.IO) {
            val serial = port ?: return@launch
            val buf = ByteArray(512)
            try {
                while (serial.isOpen) {
                    val n = serial.readBytes(buf, buf.size)
                    if (n > 0) onBytes(buf.copyOf(n))
                }
            } catch (_: Exception) {
            } finally {
                onClosed()
            }
        }
}

class SerialFlashLink(
    private val portName: String,
) : ByteLink {
    private var port: SerialPort? = null

    suspend fun open() = withContext(Dispatchers.IO) {
        val next = SerialPort.getCommPort(portName)
        next.setComPortParameters(115_200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        next.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 200, 0)
        if (!next.openPort()) error("Could not open $portName for flashing")
        port = next
        enterBootloader()
    }

    fun close() {
        runCatching { port?.closePort() }
        port = null
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val serial = port ?: error("Flash port is closed")
        serial.writeBytes(bytes, bytes.size)
        Unit
    }

    override suspend fun read(timeoutMs: Long): ByteArray = withContext(Dispatchers.IO) {
        val serial = port ?: return@withContext ByteArray(0)
        serial.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, timeoutMs.toInt().coerceAtLeast(50), 0)
        val buf = ByteArray(512)
        val n = serial.readBytes(buf, buf.size)
        if (n > 0) buf.copyOf(n) else ByteArray(0)
    }

    private suspend fun enterBootloader() {
        val serial = port ?: return
        runCatching {
            serial.clearDTR()
            serial.setRTS()
        }
        delay(100)
        runCatching {
            serial.setDTR()
            serial.clearRTS()
        }
        delay(50)
        runCatching {
            serial.clearDTR()
            serial.clearRTS()
        }
        delay(50)
    }
}
