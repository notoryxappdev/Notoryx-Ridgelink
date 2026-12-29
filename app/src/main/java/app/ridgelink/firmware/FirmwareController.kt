package app.ridgelink.firmware

import android.content.Context
import android.os.Environment
import app.ridgelink.RadioController
import app.ridgelink.core.firmware.BoardCatalog
import app.ridgelink.core.firmware.BoardTarget
import app.ridgelink.core.firmware.FirmwareRelease
import app.ridgelink.core.firmware.Uf2Guidance
import app.ridgelink.core.firmware.UpdateMethod
import app.ridgelink.core.model.ConnectionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class FirmwareUiState(
    val board: BoardTarget? = null,
    val method: UpdateMethod = UpdateMethod.UNSUPPORTED,
    val release: FirmwareRelease? = null,
    val fileName: String? = null,
    val sha256Hex: String? = null,
    val progress: Float = 0f,
    val busy: Boolean = false,
    val message: String = "Connect a Meshtastic® radio to detect the board.",
    val uf2Steps: List<String> = emptyList(),
    val warning: String = FLASH_WARNING,
)

const val FLASH_WARNING =
    "Firmware flashing can permanently disable the radio if power is lost, the wrong board image is used, or the cable is unplugged. Ridgelink downloads images only from official meshtastic/firmware GitHub releases and does not redistribute firmware. Continue only if you accept that risk."

class FirmwareController(
    private val context: Context,
    private val radio: RadioController,
    private val scope: CoroutineScope,
) {
    private val downloader = FirmwareDownloader(File(context.cacheDir, "firmware"))
    private val _state = MutableStateFlow(FirmwareUiState())
    val state: StateFlow<FirmwareUiState> = _state.asStateFlow()
    private var downloaded: DownloadedFirmware? = null

    fun refreshBoard() {
        val status = radio.meshtasticStatus.value
        val board = BoardCatalog.detect(status.hardwareModel, status.device?.name)
        val usb = radio.usbMeshtasticId() != null || radio.usb.devices().any { it.protocol.name == "MESHTASTIC" }
        val ble = status.device?.link == "BLE" || status.device?.link == "SAMPLE" || status.phase == ConnectionPhase.CONNECTED
        val method = board?.let { BoardCatalog.method(it, bleOtaAvailable = ble && it.bleOta, usbAvailable = usb) }
            ?: UpdateMethod.UNSUPPORTED
        _state.value = _state.value.copy(
            board = board,
            method = method,
            message = when {
                board == null -> "Connect a Meshtastic® radio to detect the board."
                else -> "Detected ${board.boardId} (${board.platform}). Update method: ${method.name.lowercase().replace('_', ' ')}."
            },
        )
    }

    fun checkRelease() {
        scope.launch {
            _state.value = _state.value.copy(busy = true, message = "Checking official Meshtastic firmware releases…")
            runCatching {
                withContext(Dispatchers.IO) { downloader.fetchLatest() }
            }.onSuccess { release ->
                _state.value = _state.value.copy(
                    busy = false,
                    release = release,
                    message = "Official release ${release.tag} is available.",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Could not read GitHub releases")
            }
        }
    }

    fun download() {
        val board = _state.value.board ?: return
        val method = _state.value.method
        scope.launch {
            _state.value = _state.value.copy(busy = true, progress = 0f, message = "Downloading official firmware for ${board.boardId}…")
            runCatching {
                withContext(Dispatchers.IO) { downloader.download(board, method) }
            }.onSuccess { image ->
                downloaded = image
                val steps = if (method == UpdateMethod.UF2_GUIDANCE) Uf2Guidance.steps(board.boardId, image.fileName) else emptyList()
                if (method == UpdateMethod.UF2_GUIDANCE) saveUf2(image)
                _state.value = _state.value.copy(
                    busy = false,
                    release = image.release,
                    fileName = image.fileName,
                    sha256Hex = image.sha256Hex,
                    uf2Steps = steps,
                    message = "Downloaded ${image.fileName} from ${image.release.tag}.",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Firmware download failed")
            }
        }
    }

    fun install(confirmed: Boolean) {
        if (!confirmed) {
            _state.value = _state.value.copy(message = "Confirm the flashing warning before installing firmware.")
            return
        }
        val image = downloaded ?: run {
            _state.value = _state.value.copy(message = "Download the official firmware image first.")
            return
        }
        scope.launch {
            _state.value = _state.value.copy(busy = true, progress = 0f, message = "Starting firmware update…")
            runCatching { installInternal(image) }
                .onSuccess {
                    _state.value = _state.value.copy(busy = false, progress = 1f, message = it)
                }
                .onFailure { error ->
                    _state.value = _state.value.copy(busy = false, message = error.message ?: "Firmware update failed")
                }
        }
    }

    private suspend fun installInternal(image: DownloadedFirmware): String {
        if (radio.isSampleMeshtastic()) {
            simulate(image)
            return "Sample firmware update finished for ${image.board.boardId}."
        }
        return when (_state.value.method) {
            UpdateMethod.BLE_OTA -> bleOta(image)
            UpdateMethod.USB_ESPTOOL -> usbEsp(image)
            UpdateMethod.UF2_GUIDANCE -> {
                saveUf2(image)
                "UF2 saved. Follow the on-screen steps to copy ${image.fileName} onto the bootloader drive."
            }
            UpdateMethod.UNSUPPORTED -> error("This board does not have a supported update path.")
        }
    }

    private suspend fun bleOta(image: DownloadedFirmware): String {
        val address = radio.meshtasticDevice()?.address ?: error("No Meshtastic® BLE address")
        radio.rebootIntoBleOta(image.sha256)
        radio.releaseMeshtasticForUpdate()
        delay(2_500)
        val client = BleOtaClient(context, address)
        try {
            client.connect()
            client.update(image.bytes, image.sha256Hex) { written, total ->
                _state.value = _state.value.copy(progress = written / total.toFloat(), message = "BLE OTA $written / $total")
            }
        } finally {
            client.close()
        }
        return "BLE OTA finished. Reconnect the radio after it reboots."
    }

    private suspend fun usbEsp(image: DownloadedFirmware): String {
        val deviceId = radio.usbMeshtasticId()
            ?: radio.usb.devices().firstOrNull()?.address?.toIntOrNull()
            ?: error("Attach the ESP32 board over USB before flashing.")
        radio.usb.requestPermission(deviceId)
        radio.releaseMeshtasticForUpdate()
        val flasher = EspUsbFlasher(context)
        try {
            flasher.open(deviceId)
            flasher.flash(image.bytes) { written, total ->
                _state.value = _state.value.copy(progress = written / total.toFloat(), message = "USB flash $written / $total")
            }
        } finally {
            flasher.close()
        }
        return "USB flash finished. Reconnect the radio after it reboots."
    }

    private suspend fun simulate(image: DownloadedFirmware) {
        repeat(10) { step ->
            delay(80)
            _state.value = _state.value.copy(
                progress = (step + 1) / 10f,
                message = "Sample update ${image.fileName} ${(step + 1) * 10}%",
            )
        }
    }

    private fun saveUf2(image: DownloadedFirmware) {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        dir.mkdirs()
        File(dir, image.fileName).writeBytes(image.bytes)
    }
}
