package app.ridgelink.desktop

import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.protocol.MeshCoreUuids
import app.ridgelink.core.protocol.MeshUuids
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class BleAvailability(
    val available: Boolean,
    val message: String,
)

object DesktopBle {
    fun availability(): BleAvailability {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return when {
            os.contains("linux") -> linuxAvailability()
            os.contains("win") -> BleAvailability(
                available = false,
                message = "Windows desktop BLE needs the Windows Bluetooth stack. This preview uses USB serial and TCP on Windows.",
            )
            os.contains("mac") -> BleAvailability(
                available = false,
                message = "macOS desktop BLE needs CoreBluetooth. This preview uses USB serial and TCP on macOS.",
            )
            else -> BleAvailability(false, "BLE is not available on this desktop OS. Use USB serial or TCP.")
        }
    }

    fun scan(timeoutMs: Long = 6_000): List<RadioDevice> {
        val status = availability()
        if (!status.available) return emptyList()
        return LinuxBluez.scan(timeoutMs)
    }

    fun transport(device: RadioDevice, scope: CoroutineScope): RadioTransport {
        val status = availability()
        if (!status.available) error(status.message)
        return LinuxBluezTransport(device, scope)
    }

    private fun linuxAvailability(): BleAvailability {
        val adapters = File("/sys/class/bluetooth").listFiles()?.filter { it.name.startsWith("hci") }.orEmpty()
        if (adapters.isEmpty()) {
            return BleAvailability(false, "No Linux Bluetooth adapter is present. Use USB serial or TCP.")
        }
        val bluez = runCatching {
            ProcessBuilder("busctl", "--system", "status", "org.bluez")
                .redirectErrorStream(true)
                .start()
                .waitFor(2, TimeUnit.SECONDS)
        }.getOrDefault(false)
        return if (bluez) {
            BleAvailability(true, "Linux BlueZ adapter ${adapters.first().name} is available.")
        } else {
            BleAvailability(false, "BlueZ is not running. Use USB serial or TCP.")
        }
    }
}

internal object LinuxBluez {
    fun scan(timeoutMs: Long): List<RadioDevice> {
        val adapter = adapterPath() ?: return emptyList()
        runCatching { busctl("call", "org.bluez", adapter, "org.bluez.Adapter1", "StartDiscovery") }
        Thread.sleep(timeoutMs.coerceIn(1_000, 12_000))
        runCatching { busctl("call", "org.bluez", adapter, "org.bluez.Adapter1", "StopDiscovery") }
        return managedDevices().mapNotNull { device ->
            val uuids = device.uuids.map { it.lowercase() }
            val protocol = when {
                uuids.any { it == MeshUuids.SERVICE.lowercase() } -> RadioProtocol.MESHTASTIC
                uuids.any { it == MeshCoreUuids.SERVICE.lowercase() } -> RadioProtocol.MESHCORE
                device.name.contains("meshtastic", ignoreCase = true) -> RadioProtocol.MESHTASTIC
                device.name.contains("meshcore", ignoreCase = true) -> RadioProtocol.MESHCORE
                else -> return@mapNotNull null
            }
            RadioDevice(
                address = device.address,
                name = device.name.ifBlank { device.address },
                rssi = device.rssi,
                protocol = protocol,
                link = "BLE",
            )
        }
    }

    fun adapterPath(): String? {
        val output = busctl("tree", "org.bluez")
        return Regex("/org/bluez/hci\\d+").find(output)?.value
    }

    fun devicePath(address: String): String? {
        val compact = address.replace(":", "_").uppercase()
        return managedDevices().firstOrNull { it.address.equals(address, ignoreCase = true) }?.path
            ?: adapterPath()?.let { "$it/dev_$compact" }
    }

    fun connect(path: String) {
        busctl("call", "org.bluez", path, "org.bluez.Device1", "Connect")
    }

    fun disconnect(path: String) {
        runCatching { busctl("call", "org.bluez", path, "org.bluez.Device1", "Disconnect") }
    }

    fun characteristicPath(devicePath: String, uuid: String): String? {
        val wanted = uuid.lowercase()
        val tree = busctl("tree", "org.bluez")
        val candidates = Regex("$devicePath/service[0-9a-fA-F]+/char[0-9a-fA-F]+").findAll(tree).map { it.value }
        return candidates.firstOrNull { path ->
            val value = runCatching {
                busctl("get-property", "org.bluez", path, "org.bluez.GattCharacteristic1", "UUID")
            }.getOrDefault("")
            value.lowercase().contains(wanted)
        }
    }

    fun writeCharacteristic(path: String, bytes: ByteArray) {
        val args = mutableListOf(
            "call", "org.bluez", path, "org.bluez.GattCharacteristic1", "WriteValue",
            "aya{sv}", bytes.size.toString(),
        )
        bytes.forEach { args += (it.toInt() and 0xFF).toString() }
        args += "0"
        busctl(*args.toTypedArray())
    }

    fun readCharacteristic(path: String): ByteArray {
        val output = busctl(
            "call", "org.bluez", path, "org.bluez.GattCharacteristic1", "ReadValue",
            "a{sv}", "0",
        )
        return parseByteArray(output)
    }

    fun startNotify(path: String) {
        busctl("call", "org.bluez", path, "org.bluez.GattCharacteristic1", "StartNotify")
    }

    private fun managedDevices(): List<BluezDevice> {
        val tree = busctl("tree", "org.bluez")
        return Regex("/org/bluez/hci\\d+/dev_[0-9A-Fa-f_]+").findAll(tree).map { match ->
            val path = match.value
            val address = runCatching {
                quoted(busctl("get-property", "org.bluez", path, "org.bluez.Device1", "Address"))
            }.getOrDefault(path.substringAfterLast("dev_").replace("_", ":"))
            val name = runCatching {
                quoted(busctl("get-property", "org.bluez", path, "org.bluez.Device1", "Name"))
            }.getOrDefault("")
            val rssi = runCatching {
                busctl("get-property", "org.bluez", path, "org.bluez.Device1", "RSSI")
                    .filter { it.isDigit() || it == '-' }.toIntOrNull()
            }.getOrNull()
            val uuids = runCatching {
                Regex("[0-9a-fA-F-]{36}").findAll(
                    busctl("get-property", "org.bluez", path, "org.bluez.Device1", "UUIDs"),
                ).map { it.value }.toList()
            }.getOrDefault(emptyList())
            BluezDevice(path, address, name, rssi, uuids)
        }.toList()
    }

    private fun quoted(output: String): String =
        Regex("\"([^\"]*)\"").find(output)?.groupValues?.get(1).orEmpty()

    private fun parseByteArray(output: String): ByteArray {
        val numbers = Regex("\\b\\d+\\b").findAll(output).map { it.value.toInt() }.toList()
        if (numbers.isEmpty()) return ByteArray(0)
        val size = numbers.first()
        return numbers.drop(1).take(size).map { it.toByte() }.toByteArray()
    }

    fun busctl(vararg args: String): String {
        val process = ProcessBuilder(listOf("busctl", "--system") + args)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(8, TimeUnit.SECONDS)
        val text = process.inputStream.bufferedReader().readText()
        if (!finished) {
            process.destroyForcibly()
            error("BlueZ call timed out")
        }
        if (process.exitValue() != 0) error(text.ifBlank { "BlueZ call failed" })
        return text
    }

    private data class BluezDevice(
        val path: String,
        val address: String,
        val name: String,
        val rssi: Int?,
        val uuids: List<String>,
    )
}

class LinuxBluezTransport(
    private val device: RadioDevice,
    private val scope: CoroutineScope,
) : RadioTransport {
    override val kind: TransportKind = TransportKind.BLE
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private var reader: Job? = null
    private var devicePath: String? = null
    private var writePath: String? = null
    private var readPath: String? = null

    override suspend fun connect() = withContext(Dispatchers.IO) {
        _state.value = TransportState.CONNECTING
        val path = LinuxBluez.devicePath(device.address) ?: error("BLE device ${device.address} is not in the BlueZ cache")
        LinuxBluez.connect(path)
        delay(800)
        val mesh = device.protocol == RadioProtocol.MESHTASTIC
        writePath = LinuxBluez.characteristicPath(path, if (mesh) MeshUuids.TORADIO else MeshCoreUuids.RX)
            ?: error("Radio write characteristic was not found")
        readPath = LinuxBluez.characteristicPath(path, if (mesh) MeshUuids.FROMRADIO else MeshCoreUuids.TX)
            ?: error("Radio read characteristic was not found")
        if (mesh) {
            LinuxBluez.characteristicPath(path, MeshUuids.FROMNUM)?.let { LinuxBluez.startNotify(it) }
        } else {
            LinuxBluez.startNotify(readPath!!)
        }
        devicePath = path
        reader = scope.launch(Dispatchers.IO) {
            val from = readPath ?: return@launch
            while (isActive && _state.value == TransportState.CONNECTED || _state.value == TransportState.CONNECTING) {
                val chunk = runCatching { LinuxBluez.readCharacteristic(from) }.getOrDefault(ByteArray(0))
                if (chunk.isNotEmpty()) incomingChannel.trySend(chunk)
                delay(if (mesh) 120 else 80)
            }
        }
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        _state.value = TransportState.DISCONNECTING
        reader?.cancel()
        devicePath?.let { LinuxBluez.disconnect(it) }
        _state.value = TransportState.IDLE
        incomingChannel.close()
        Unit
    }

    override suspend fun write(payload: ByteArray) = withContext(Dispatchers.IO) {
        val path = writePath ?: error("BLE write characteristic is closed")
        LinuxBluez.writeCharacteristic(path, payload)
    }
}
