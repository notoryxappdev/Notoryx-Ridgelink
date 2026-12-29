package app.ridgelink.core.firmware

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

object FirmwareArchive {
    fun entryNames(zipBytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) names += entry.name.substringAfterLast('/')
                zip.closeEntry()
            }
        }
        return names
    }

    fun extract(zipBytes: ByteArray, fileName: String): ByteArray {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && name.equals(fileName, ignoreCase = true)) {
                    return zip.readBytes()
                }
                zip.closeEntry()
            }
        }
        error("Firmware archive is missing $fileName")
    }
}
