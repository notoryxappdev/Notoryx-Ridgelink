package app.ridgelink.core.firmware

/**
 * Public ESP32 ROM bootloader framing used by esptool-style USB flashing.
 * Packets are SLIP framed. Multi-byte fields are little-endian.
 */
object EspSlip {
    const val END: Byte = 0xC0.toByte()
    const val ESC: Byte = 0xDB.toByte()
    const val ESC_END: Byte = 0xDC.toByte()
    const val ESC_ESC: Byte = 0xDD.toByte()

    fun encode(payload: ByteArray): ByteArray {
        val out = ArrayList<Byte>(payload.size + 4)
        out += END
        payload.forEach { byte ->
            when (byte) {
                END -> {
                    out += ESC
                    out += ESC_END
                }
                ESC -> {
                    out += ESC
                    out += ESC_ESC
                }
                else -> out += byte
            }
        }
        out += END
        return out.toByteArray()
    }

    class Decoder {
        private val buf = ArrayList<Byte>()
        private var escaped = false
        private var started = false

        fun offer(bytes: ByteArray): List<ByteArray> {
            val frames = mutableListOf<ByteArray>()
            bytes.forEach { byte ->
                when {
                    byte == END -> {
                        if (started && buf.isNotEmpty()) frames += buf.toByteArray()
                        buf.clear()
                        started = true
                        escaped = false
                    }
                    !started -> Unit
                    escaped -> {
                        buf += if (byte == ESC_END) END else if (byte == ESC_ESC) ESC else byte
                        escaped = false
                    }
                    byte == ESC -> escaped = true
                    else -> buf += byte
                }
            }
            return frames
        }
    }
}

object EspFlashProtocol {
    const val FLASH_BEGIN = 0x02
    const val FLASH_DATA = 0x03
    const val FLASH_END = 0x04
    const val SYNC = 0x08
    const val SPI_ATTACH = 0x0D
    const val BLOCK = 0x400
    const val FLASH_OFFSET_FACTORY = 0

    fun command(opcode: Int, data: ByteArray, checksum: Int = 0): ByteArray {
        val out = ByteArray(8 + data.size)
        out[0] = 0x00
        out[1] = opcode.toByte()
        putShort(out, 2, data.size)
        putInt(out, 4, checksum)
        data.copyInto(out, 8)
        return EspSlip.encode(out)
    }

    fun sync(): ByteArray {
        val data = ByteArray(36)
        data[0] = 0x07
        data[1] = 0x07
        data[2] = 0x12
        data[3] = 0x20
        for (i in 4 until 36) data[i] = 0x55
        return command(SYNC, data)
    }

    fun spiAttach(): ByteArray = command(SPI_ATTACH, ByteArray(8))

    fun flashBegin(size: Int, offset: Int = FLASH_OFFSET_FACTORY, block: Int = BLOCK): ByteArray {
        val blocks = (size + block - 1) / block
        val data = ByteArray(16)
        putInt(data, 0, size)
        putInt(data, 4, blocks)
        putInt(data, 8, block)
        putInt(data, 12, offset)
        return command(FLASH_BEGIN, data)
    }

    fun flashData(sequence: Int, chunk: ByteArray): ByteArray {
        val data = ByteArray(16 + chunk.size)
        putInt(data, 0, chunk.size)
        putInt(data, 4, sequence)
        chunk.copyInto(data, 16)
        return command(FLASH_DATA, data, checksum(chunk))
    }

    fun flashEnd(reboot: Boolean = true): ByteArray {
        val data = ByteArray(4)
        putInt(data, 0, if (reboot) 0 else 1)
        return command(FLASH_END, data)
    }

    fun checksum(data: ByteArray): Int {
        var value = 0xEF
        data.forEach { value = value xor (it.toInt() and 0xFF) }
        return value
    }

    fun responseOk(frame: ByteArray): Boolean {
        if (frame.size < 10) return false
        if (frame[0] != 0x01.toByte()) return false
        val size = (frame[2].toInt() and 0xFF) or ((frame[3].toInt() and 0xFF) shl 8)
        if (frame.size < 8 + size || size < 2) return false
        val statusIndex = if (size >= 4) 8 + size - 4 else 8 + size - 2
        return frame[statusIndex] == 0.toByte()
    }

    fun putShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }
}

object BleOtaProtocol {
    const val SERVICE = "4FAFC201-1FB5-459E-8FCC-C5C9C331914B"
    const val WRITE = "62ec0272-3ec5-11eb-b378-0242ac130005"
    const val NOTIFY = "62ec0272-3ec5-11eb-b378-0242ac130003"
    const val LEGACY_SERVICE = "cb0b9a0b-a84c-4c0d-bdbb-442e3144ee30"

    fun versionCommand(): ByteArray = "VERSION\n".toByteArray()
    fun startCommand(size: Int, sha256Hex: String): ByteArray = "OTA $size $sha256Hex\n".toByteArray()
    fun isOk(response: String): Boolean = response.trim() == "OK" || response.trim().startsWith("OK ")
    fun isAck(response: String): Boolean = response.trim() == "ACK"
    fun isError(response: String): Boolean = response.trim().startsWith("ERR")
}

object Uf2Guidance {
    fun steps(boardId: String, fileName: String): List<String> = listOf(
        "Firmware flashing can brick the radio if the wrong board file is used.",
        "Download $fileName for $boardId from the official Meshtastic firmware release.",
        "Connect the nRF52 or RP2040 board over USB.",
        "Double-press reset so the UF2 bootloader drive appears.",
        "Copy $fileName onto that drive and wait for the board to reboot.",
        "If the copy is interrupted, reconnect and copy the file again.",
    )
}
