package app.ridgelink.desktop

import app.ridgelink.core.firmware.BoardCatalog
import app.ridgelink.core.firmware.BoardTarget
import app.ridgelink.core.firmware.EspFlashSession
import app.ridgelink.core.firmware.FirmwareArchive
import app.ridgelink.core.firmware.FirmwareManifestParser
import app.ridgelink.core.firmware.FirmwareRelease
import app.ridgelink.core.firmware.Uf2Guidance
import app.ridgelink.core.firmware.UpdateMethod
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

const val DESKTOP_FLASH_WARNING =
    "Firmware flashing can permanently disable the radio if power is lost, the wrong board image is used, or the cable is unplugged. Ridgelink downloads images only from official meshtastic/firmware GitHub releases and does not redistribute firmware. Continue only if you accept that risk."

const val DESKTOP_USER_AGENT = "Ridgelink/0.5.0 (+https://github.com/notoryxappdev/Notoryx-Ridgelink)"

data class DesktopFirmwareState(
    val board: BoardTarget? = null,
    val method: UpdateMethod = UpdateMethod.UNSUPPORTED,
    val release: FirmwareRelease? = null,
    val fileName: String? = null,
    val sha256Hex: String? = null,
    val progress: Float = 0f,
    val busy: Boolean = false,
    val message: String = "Connect a Meshtastic® radio to detect the board.",
    val uf2Steps: List<String> = emptyList(),
    val warning: String = DESKTOP_FLASH_WARNING,
)

data class DesktopFirmwareImage(
    val release: FirmwareRelease,
    val board: BoardTarget,
    val fileName: String,
    val bytes: ByteArray,
    val sha256: ByteArray,
    val sha256Hex: String,
)

class DesktopFirmware(
    private val cacheDir: File = File(System.getProperty("user.home"), ".ridgelink/firmware"),
) {
    fun detect(hardwareModel: String?, deviceName: String?, usbAvailable: Boolean, bleAvailable: Boolean): DesktopFirmwareState {
        val board = BoardCatalog.detect(hardwareModel, deviceName)
        val method = board?.let {
            BoardCatalog.method(it, bleOtaAvailable = bleAvailable && it.bleOta, usbAvailable = usbAvailable)
        } ?: UpdateMethod.UNSUPPORTED
        return DesktopFirmwareState(
            board = board,
            method = method,
            message = when {
                board == null -> "Connect a Meshtastic® radio to detect the board."
                else -> "Detected ${board.boardId} (${board.platform}). Update method: ${method.name.lowercase().replace('_', ' ')}."
            },
        )
    }

    fun fetchLatest(): FirmwareRelease {
        val json = getText("https://api.github.com/repos/meshtastic/firmware/releases/latest")
        return FirmwareManifestParser.parseRelease(json)
    }

    fun download(board: BoardTarget, method: UpdateMethod, release: FirmwareRelease = fetchLatest()): DesktopFirmwareImage {
        val zipUrl = release.zipUrls[board.platform]
            ?: error("Official release ${release.tag} has no ${board.platform} firmware zip")
        val zip = getBytes(zipUrl)
        val names = FirmwareArchive.entryNames(zip)
        val asset = BoardCatalog.preferredAsset(board.boardId, names, board.family, method)
            ?: error("Official ${board.platform} zip has no image for ${board.boardId}")
        val image = FirmwareArchive.extract(zip, asset.fileName)
        cacheDir.mkdirs()
        File(cacheDir, asset.fileName).writeBytes(image)
        val digest = MessageDigest.getInstance("SHA-256").digest(image)
        return DesktopFirmwareImage(
            release = release,
            board = board,
            fileName = asset.fileName,
            bytes = image,
            sha256 = digest,
            sha256Hex = digest.joinToString("") { "%02x".format(it) },
        )
    }

    suspend fun flashEsp(portName: String, image: ByteArray, onProgress: (Int, Int) -> Unit) {
        val link = SerialFlashLink(portName)
        try {
            link.open()
            EspFlashSession(link).flash(image, onProgress = onProgress)
        } finally {
            link.close()
        }
    }

    fun uf2Steps(boardId: String, fileName: String): List<String> = Uf2Guidance.steps(boardId, fileName)

    fun saveImage(image: DesktopFirmwareImage): File {
        cacheDir.mkdirs()
        val file = File(cacheDir, image.fileName)
        file.writeBytes(image.bytes)
        return file
    }

    private fun getText(url: String): String = getBytes(url).decodeToString()

    private fun getBytes(url: String): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json")
            instanceFollowRedirects = true
        }
        connection.inputStream.use { input ->
            if (connection.responseCode !in 200..299) {
                error("Download failed (${connection.responseCode}) for $url")
            }
            return input.readBytes()
        }
    }
}
