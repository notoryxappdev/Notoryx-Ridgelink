package app.ridgelink.core.voice

/**
 * Original IMA ADPCM codec for short LoRa voice notes.
 * PCM is 16-bit little-endian mono.
 */
object ImaAdpcm {
    private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)
    private val STEP = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230,
        253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
        1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327,
        3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442,
        11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
        32767,
    )

    fun encode(pcm: ShortArray): ByteArray {
        if (pcm.isEmpty()) return ByteArray(0)
        var predictor = pcm[0].toInt()
        var index = 0
        val out = ArrayList<Byte>(pcm.size / 2 + 4)
        out += (predictor and 0xFF).toByte()
        out += ((predictor shr 8) and 0xFF).toByte()
        out += 0
        out += 0
        var nibbleHigh = false
        var packed = 0
        for (i in 1 until pcm.size) {
            val sample = pcm[i].toInt()
            var diff = sample - predictor
            var code = 0
            if (diff < 0) {
                code = 8
                diff = -diff
            }
            var step = STEP[index]
            var delta = step shr 3
            if (diff >= step) {
                code = code or 4
                diff -= step
                delta += step
            }
            step = step shr 1
            if (diff >= step) {
                code = code or 2
                diff -= step
                delta += step
            }
            step = step shr 1
            if (diff >= step) {
                code = code or 1
                delta += step
            }
            predictor += if (code and 8 != 0) -delta else delta
            predictor = predictor.coerceIn(-32768, 32767)
            index = (index + INDEX[code]).coerceIn(0, 88)
            if (!nibbleHigh) {
                packed = code and 0x0F
                nibbleHigh = true
            } else {
                out += (packed or ((code and 0x0F) shl 4)).toByte()
                nibbleHigh = false
            }
        }
        if (nibbleHigh) out += packed.toByte()
        return out.toByteArray()
    }

    fun decode(adpcm: ByteArray): ShortArray {
        if (adpcm.size < 4) return ShortArray(0)
        var predictor = (adpcm[0].toInt() and 0xFF) or ((adpcm[1].toInt() and 0xFF) shl 8)
        if (predictor >= 32768) predictor -= 65536
        var index = adpcm[2].toInt() and 0xFF
        val samples = ArrayList<Short>()
        samples += predictor.toShort()
        for (i in 4 until adpcm.size) {
            val value = adpcm[i].toInt() and 0xFF
            predictor = decodeNibble(value and 0x0F, predictor, index).also { index = it.second }.first
            samples += predictor.toShort()
            predictor = decodeNibble(value shr 4, predictor, index).also { index = it.second }.first
            samples += predictor.toShort()
        }
        return samples.toShortArray()
    }

    private fun decodeNibble(code: Int, predictorIn: Int, indexIn: Int): Pair<Int, Int> {
        val step = STEP[indexIn.coerceIn(0, 88)]
        var delta = step shr 3
        if (code and 4 != 0) delta += step
        if (code and 2 != 0) delta += step shr 1
        if (code and 1 != 0) delta += step shr 2
        var predictor = predictorIn + if (code and 8 != 0) -delta else delta
        predictor = predictor.coerceIn(-32768, 32767)
        val index = (indexIn + INDEX[code and 0x0F]).coerceIn(0, 88)
        return predictor to index
    }

    fun downsampleHalf(pcm: ShortArray): ShortArray {
        if (pcm.size < 2) return pcm
        return ShortArray(pcm.size / 2) { i ->
            (((pcm[i * 2].toInt() + pcm[i * 2 + 1].toInt()) / 2).toShort())
        }
    }
}

data class VoiceFragment(
    val noteId: Int,
    val sequence: Int,
    val total: Int,
    val sampleRate: Int,
    val payload: ByteArray,
)

object VoiceFraming {
    const val MAGIC = 0x524C5631 // RLV1
    const val HEADER = 16
    const val MAX_PAYLOAD = 180
    const val MAX_SECONDS = 2
    const val RECORD_RATE = 8000
    const val AIR_RATE = 4000

    fun split(noteId: Int, adpcm: ByteArray, sampleRate: Int = AIR_RATE): List<ByteArray> {
        val chunks = adpcm.toList().chunked(MAX_PAYLOAD).ifEmpty { listOf(emptyList()) }
        return chunks.mapIndexed { index, chunk ->
            val payload = chunk.toByteArray()
            val out = ByteArray(HEADER + payload.size)
            putInt(out, 0, MAGIC)
            putInt(out, 4, noteId)
            putShort(out, 8, index)
            putShort(out, 10, chunks.size)
            putShort(out, 12, sampleRate)
            putShort(out, 14, payload.size)
            payload.copyInto(out, HEADER)
            out
        }
    }

    fun parse(bytes: ByteArray): VoiceFragment? {
        if (bytes.size < HEADER) return null
        if (getInt(bytes, 0) != MAGIC) return null
        val size = getShort(bytes, 14)
        if (bytes.size < HEADER + size) return null
        return VoiceFragment(
            noteId = getInt(bytes, 4),
            sequence = getShort(bytes, 8),
            total = getShort(bytes, 10),
            sampleRate = getShort(bytes, 12),
            payload = bytes.copyOfRange(HEADER, HEADER + size),
        )
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun putShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value shr 8) and 0xFF).toByte()
        target[offset + 1] = (value and 0xFF).toByte()
    }

    private fun getInt(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 24) or
            ((source[offset + 1].toInt() and 0xFF) shl 16) or
            ((source[offset + 2].toInt() and 0xFF) shl 8) or
            (source[offset + 3].toInt() and 0xFF)

    private fun getShort(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 8) or (source[offset + 1].toInt() and 0xFF)
}

class VoiceAssembler {
    private val parts = mutableMapOf<Int, Array<ByteArray?>>()
    private val totals = mutableMapOf<Int, Int>()
    private val rates = mutableMapOf<Int, Int>()

    fun offer(fragment: VoiceFragment): ByteArray? {
        val slots = parts.getOrPut(fragment.noteId) { arrayOfNulls(fragment.total) }
        if (fragment.sequence in slots.indices) slots[fragment.sequence] = fragment.payload
        totals[fragment.noteId] = fragment.total
        rates[fragment.noteId] = fragment.sampleRate
        if (slots.any { it == null }) return null
        val joined = slots.filterNotNull().fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        parts.remove(fragment.noteId)
        totals.remove(fragment.noteId)
        return joined
    }

    fun sampleRate(noteId: Int): Int = rates[noteId] ?: VoiceFraming.AIR_RATE
}
