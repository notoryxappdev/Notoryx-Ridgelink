package app.ridgelink.firmware

import app.ridgelink.core.firmware.BoardTarget
import app.ridgelink.core.firmware.FirmwareArchive
import app.ridgelink.core.firmware.FirmwareManifestParser
import app.ridgelink.core.firmware.FirmwareRelease
import app.ridgelink.core.firmware.UpdateMethod
import app.ridgelink.core.firmware.BoardCatalog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class DownloadedFirmware(
    val release: FirmwareRelease,
    val board: BoardTarget,
    val fileName: String,
    val bytes: ByteArray,
    val sha256: ByteArray,
    val sha256Hex: String,
)

class FirmwareDownloader(
    private val cacheDir: File,
    private val userAgent: String = "Ridgelink/0.5.0 (+https://github.com/notoryxappdev/Notoryx-Ridgelink)",
) {
    fun fetchLatest(): FirmwareRelease {
        val json = getText("https://api.github.com/repos/meshtastic/firmware/releases/latest")
        return FirmwareManifestParser.parseRelease(json)
    }

    fun download(board: BoardTarget, method: UpdateMethod, release: FirmwareRelease = fetchLatest()): DownloadedFirmware {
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
        return DownloadedFirmware(
            release = release,
            board = board,
            fileName = asset.fileName,
            bytes = image,
            sha256 = digest,
            sha256Hex = digest.joinToString("") { "%02x".format(it) },
        )
    }

    private fun getText(url: String): String = getBytes(url).decodeToString()

    private fun getBytes(url: String): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", userAgent)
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
