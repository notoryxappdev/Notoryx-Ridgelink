package app.ridgelink.core.firmware

interface ByteLink {
    suspend fun write(bytes: ByteArray)
    suspend fun read(timeoutMs: Long): ByteArray
}

/**
 * ESP32 ROM bootloader flash sequence: sync, attach SPI, write blocks, reboot.
 */
class EspFlashSession(
    private val link: ByteLink,
    private val decoder: EspSlip.Decoder = EspSlip.Decoder(),
) {
    suspend fun sync(attempts: Int = 8) {
        repeat(attempts) {
            link.write(EspFlashProtocol.sync())
            val frames = readFrames(400)
            if (frames.any { EspFlashProtocol.responseOk(it) || it.getOrNull(1) == EspFlashProtocol.SYNC.toByte() }) {
                return
            }
        }
        error("ESP32 bootloader did not answer SYNC. Hold BOOT, tap RESET, then retry.")
    }

    suspend fun flash(image: ByteArray, offset: Int = EspFlashProtocol.FLASH_OFFSET_FACTORY, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        require(image.isNotEmpty()) { "Firmware image is empty" }
        sync()
        command(EspFlashProtocol.spiAttach())
        command(EspFlashProtocol.flashBegin(image.size, offset))
        var sequence = 0
        var written = 0
        while (written < image.size) {
            val end = minOf(written + EspFlashProtocol.BLOCK, image.size)
            val chunk = image.copyOfRange(written, end).let { block ->
                if (block.size == EspFlashProtocol.BLOCK) block else block.copyOf(EspFlashProtocol.BLOCK)
            }
            command(EspFlashProtocol.flashData(sequence, chunk))
            written = end
            sequence += 1
            onProgress(written, image.size)
        }
        command(EspFlashProtocol.flashEnd(reboot = true))
    }

    private suspend fun command(packet: ByteArray) {
        link.write(packet)
        val frames = readFrames(2_000)
        if (frames.none { EspFlashProtocol.responseOk(it) }) {
            error("ESP32 bootloader rejected a flash command")
        }
    }

    private suspend fun readFrames(timeoutMs: Long): List<ByteArray> {
        val deadline = System.currentTimeMillis() + timeoutMs
        val frames = mutableListOf<ByteArray>()
        while (System.currentTimeMillis() < deadline) {
            val bytes = link.read(80)
            if (bytes.isNotEmpty()) frames += decoder.offer(bytes)
            if (frames.isNotEmpty()) return frames
        }
        return frames
    }
}

/**
 * Meshtastic® BLE OTA handshake and chunked write.
 */
class BleOtaSession(
    private val link: ByteLink,
) {
    suspend fun update(image: ByteArray, sha256Hex: String, chunkSize: Int = 512, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        require(image.isNotEmpty()) { "Firmware image is empty" }
        link.write(BleOtaProtocol.startCommand(image.size, sha256Hex))
        waitForOk(8_000)
        var written = 0
        while (written < image.size) {
            val end = minOf(written + chunkSize, image.size)
            link.write(image.copyOfRange(written, end))
            written = end
            onProgress(written, image.size)
            val note = readText(1_500)
            if (note != null && BleOtaProtocol.isError(note)) error(note)
        }
        val done = readText(8_000)
        if (done != null && BleOtaProtocol.isError(done)) error(done)
        if (done != null && !BleOtaProtocol.isAck(done) && !BleOtaProtocol.isOk(done)) {
            // Some loaders reboot without a final ACK after the last chunk.
        }
    }

    private suspend fun waitForOk(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val text = readText(400) ?: continue
            if (BleOtaProtocol.isError(text)) error(text)
            if (BleOtaProtocol.isOk(text)) return
        }
        error("BLE OTA loader did not accept the firmware hash")
    }

    private suspend fun readText(timeoutMs: Long): String? {
        val bytes = link.read(timeoutMs)
        if (bytes.isEmpty()) return null
        return bytes.decodeToString()
    }
}
