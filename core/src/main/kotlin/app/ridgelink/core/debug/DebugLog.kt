package app.ridgelink.core.debug

import java.io.File
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class DebugMeta(
    val appVersion: String,
    val osName: String,
    val osVersion: String,
    val deviceModel: String,
    val radioModel: String?,
    val radioFirmware: String?,
    val radioLink: String?,
)

fun interface FrameRedactor {
    fun redact(payload: ByteArray): ByteArray
}

/**
 * Rolling local log of connection events and radio frames.
 * Frames are stored on disk only. Exports redact message text unless asked.
 * Nothing is uploaded.
 */
class DebugLog(
    private val directory: File,
    private val maxBytes: Long = 512_000,
    private val clock: () -> Instant = { Instant.now() },
) {
    private val eventsFile = File(directory, "events.log")
    private val framesFile = File(directory, "frames.log")
    private val includeTextFile = File(directory, "include-text")
    private val lock = Any()

    init {
        directory.mkdirs()
    }

    fun includeMessageText(): Boolean = synchronized(lock) {
        includeTextFile.exists() && includeTextFile.readText().trim() == "1"
    }

    fun setIncludeMessageText(include: Boolean) {
        synchronized(lock) {
            directory.mkdirs()
            includeTextFile.writeText(if (include) "1" else "0")
        }
    }

    fun event(message: String) {
        append(eventsFile, "${clock()} EVENT $message")
    }

    fun frame(protocol: String, direction: String, kind: String, payload: ByteArray) {
        append(framesFile, "${clock()} FRAME $protocol $direction $kind ${payload.toHex()}")
    }

    fun exportZip(
        target: File,
        meta: DebugMeta,
        includeMessageText: Boolean,
        redact: (protocol: String, payload: ByteArray) -> ByteArray,
    ) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("meta.txt"))
            zip.write(metaText(meta, includeMessageText).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("events.log"))
            zip.write(readOrEmpty(eventsFile).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("frames.log"))
            zip.write(exportFrames(includeMessageText, redact).toByteArray())
            zip.closeEntry()
        }
    }

    fun eventText(): String = synchronized(lock) { readOrEmpty(eventsFile) }

    fun frameText(): String = synchronized(lock) { readOrEmpty(framesFile) }

    private fun exportFrames(
        includeMessageText: Boolean,
        redact: (protocol: String, payload: ByteArray) -> ByteArray,
    ): String {
        val raw = synchronized(lock) { readOrEmpty(framesFile) }
        if (includeMessageText) return raw
        return raw.lineSequence().joinToString("\n") { line ->
            val parts = line.split(' ', limit = 6)
            if (parts.size < 6 || parts[1] != "FRAME") return@joinToString line
            val payload = parts[5].fromHex() ?: return@joinToString line
            val redacted = redact(parts[2], payload)
            "${parts[0]} FRAME ${parts[2]} ${parts[3]} ${parts[4]} ${redacted.toHex()}"
        }.let { if (raw.endsWith("\n") && it.isNotEmpty()) "$it\n" else it }
    }

    private fun metaText(meta: DebugMeta, includeMessageText: Boolean): String = buildString {
        appendLine("Ridgelink debug log")
        appendLine("appVersion=${meta.appVersion}")
        appendLine("osName=${meta.osName}")
        appendLine("osVersion=${meta.osVersion}")
        appendLine("deviceModel=${meta.deviceModel}")
        appendLine("radioModel=${meta.radioModel ?: "unknown"}")
        appendLine("radioFirmware=${meta.radioFirmware ?: "unknown"}")
        appendLine("radioLink=${meta.radioLink ?: "unknown"}")
        appendLine("includeMessageText=$includeMessageText")
        appendLine("uploaded=false")
        appendLine("Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.")
        appendLine("This project is not affiliated with or endorsed by the Meshtastic project.")
    }

    private fun append(file: File, line: String) {
        synchronized(lock) {
            directory.mkdirs()
            file.appendText(line + "\n")
            trim(file)
        }
    }

    private fun trim(file: File) {
        if (!file.exists() || file.length() <= maxBytes) return
        val lines = file.readLines()
        val kept = lines.takeLast((lines.size / 2).coerceAtLeast(1))
        file.writeText(kept.joinToString("\n", postfix = "\n"))
    }

    private fun readOrEmpty(file: File): String = if (file.exists()) file.readText() else ""
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.fromHex(): ByteArray? {
    if (length % 2 != 0) return null
    return runCatching {
        ByteArray(length / 2) { index ->
            substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }.getOrNull()
}
