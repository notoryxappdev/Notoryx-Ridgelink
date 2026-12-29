package app.ridgelink.core

import app.ridgelink.core.firmware.BleOtaSession
import app.ridgelink.core.firmware.ByteLink
import app.ridgelink.core.firmware.EspFlashProtocol
import app.ridgelink.core.firmware.EspFlashSession
import app.ridgelink.core.firmware.EspSlip
import app.ridgelink.core.firmware.FirmwareArchive
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashSessionTest {
    @Test
    fun extractsNamedFirmwareFromZip() {
        val zip = zipOf("firmware-heltec-v3-2.7.26.bin" to byteArrayOf(1, 2, 3, 4))
        assertEquals(listOf("firmware-heltec-v3-2.7.26.bin"), FirmwareArchive.entryNames(zip))
        assertContentEquals(byteArrayOf(1, 2, 3, 4), FirmwareArchive.extract(zip, "firmware-heltec-v3-2.7.26.bin"))
    }

    @Test
    fun flashesEsp32ImageThroughRomCommands() = runTest {
        val rom = FakeEspRom()
        val image = ByteArray(1500) { it.toByte() }
        var last = 0
        EspFlashSession(rom).flash(image) { written, _ -> last = written }
        assertEquals(image.size, last)
        assertTrue(rom.commands.contains(EspFlashProtocol.SYNC))
        assertTrue(rom.commands.contains(EspFlashProtocol.FLASH_BEGIN))
        assertTrue(rom.commands.contains(EspFlashProtocol.FLASH_DATA))
        assertTrue(rom.commands.contains(EspFlashProtocol.FLASH_END))
        assertTrue(rom.writtenBytes >= image.size)
    }

    @Test
    fun streamsBleOtaAfterLoaderAcceptsHash() = runTest {
        val loader = FakeOtaLoader()
        val image = ByteArray(1200) { 7 }
        var last = 0
        BleOtaSession(loader).update(image, "abcd") { written, _ -> last = written }
        assertEquals(image.size, last)
        assertTrue(loader.started)
        assertContentEquals(image, loader.received.toByteArray())
    }

    private fun zipOf(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

private class FakeEspRom : ByteLink {
    val commands = mutableListOf<Int>()
    var writtenBytes = 0
    private val decoder = EspSlip.Decoder()
    private val replies = ArrayDeque<ByteArray>()

    override suspend fun write(bytes: ByteArray) {
        decoder.offer(bytes).forEach { frame ->
            val opcode = frame[1].toInt() and 0xFF
            commands += opcode
            if (opcode == EspFlashProtocol.FLASH_DATA) {
                val size = (frame[8].toInt() and 0xFF) or ((frame[9].toInt() and 0xFF) shl 8)
                writtenBytes += size.coerceAtMost(EspFlashProtocol.BLOCK)
            }
            replies += EspSlip.encode(ok(opcode))
        }
    }

    override suspend fun read(timeoutMs: Long): ByteArray = replies.removeFirstOrNull() ?: ByteArray(0)

    private fun ok(opcode: Int): ByteArray {
        val frame = ByteArray(10)
        frame[0] = 0x01
        frame[1] = opcode.toByte()
        frame[2] = 2
        return frame
    }
}

private class FakeOtaLoader : ByteLink {
    var started = false
    val received = ArrayList<Byte>()
    private val replies = ArrayDeque<ByteArray>()
    private var expected = 0

    override suspend fun write(bytes: ByteArray) {
        val text = bytes.decodeToString()
        if (text.startsWith("OTA ")) {
            started = true
            expected = text.split(" ")[1].toInt()
            replies += "ERASING\n".toByteArray()
            replies += "OK\n".toByteArray()
            return
        }
        bytes.forEach { received += it }
        if (received.size >= expected && expected > 0) replies += "ACK".toByteArray()
    }

    override suspend fun read(timeoutMs: Long): ByteArray = replies.removeFirstOrNull() ?: ByteArray(0)
}
