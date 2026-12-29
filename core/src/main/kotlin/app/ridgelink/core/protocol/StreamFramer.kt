package app.ridgelink.core.protocol

/**
 * Meshtastic® stream framing used by USB serial and TCP (port 4403).
 * BLE carries one protobuf per GATT operation and does not use this header.
 *
 * Frame: 0x94 0xC3 LEN_HI LEN_LO payload[0..512]
 */
object StreamFramer {
    const val START1: Int = 0x94
    const val START2: Int = 0xC3
    const val MAX_PAYLOAD: Int = 512
    val WAKE_BYTES: ByteArray = byteArrayOf(
        START1.toByte(),
        START1.toByte(),
        START1.toByte(),
        START1.toByte(),
    )

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size <= MAX_PAYLOAD) {
            "Payload ${payload.size} exceeds $MAX_PAYLOAD bytes"
        }
        val out = ByteArray(4 + payload.size)
        out[0] = START1.toByte()
        out[1] = START2.toByte()
        out[2] = ((payload.size shr 8) and 0xFF).toByte()
        out[3] = (payload.size and 0xFF).toByte()
        payload.copyInto(out, destinationOffset = 4)
        return out
    }

    /**
     * Incremental decoder that resynchronises after garbage, matching the
     * firmware StreamAPI state machine.
     */
    class Decoder {
        private enum class State {
            SCAN_START1,
            EXPECT_START2,
            READ_LEN_HI,
            READ_LEN_LO,
            READ_PAYLOAD,
        }

        private var state = State.SCAN_START1
        private var lenHi = 0
        private var expected = 0
        private val payload = ArrayList<Byte>(MAX_PAYLOAD)
        private val debug = StringBuilder()

        fun offer(bytes: ByteArray): DecodeResult {
            val frames = mutableListOf<ByteArray>()
            for (b in bytes) {
                val value = b.toInt() and 0xFF
                when (state) {
                    State.SCAN_START1 -> {
                        if (value == START1) {
                            state = State.EXPECT_START2
                        } else {
                            debug.append(value.toChar())
                        }
                    }
                    State.EXPECT_START2 -> {
                        when (value) {
                            START2 -> state = State.READ_LEN_HI
                            START1 -> state = State.EXPECT_START2
                            else -> {
                                debug.append(START1.toChar())
                                debug.append(value.toChar())
                                state = State.SCAN_START1
                            }
                        }
                    }
                    State.READ_LEN_HI -> {
                        lenHi = value
                        state = State.READ_LEN_LO
                    }
                    State.READ_LEN_LO -> {
                        expected = (lenHi shl 8) or value
                        if (expected > MAX_PAYLOAD) {
                            state = State.SCAN_START1
                        } else if (expected == 0) {
                            frames += ByteArray(0)
                            state = State.SCAN_START1
                        } else {
                            payload.clear()
                            state = State.READ_PAYLOAD
                        }
                    }
                    State.READ_PAYLOAD -> {
                        payload += b
                        if (payload.size == expected) {
                            frames += payload.toByteArray()
                            payload.clear()
                            state = State.SCAN_START1
                        }
                    }
                }
            }
            val text = debug.toString()
            debug.clear()
            return DecodeResult(frames, text)
        }

        fun reset() {
            state = State.SCAN_START1
            payload.clear()
            debug.clear()
        }
    }

    data class DecodeResult(
        val frames: List<ByteArray>,
        val debugText: String,
    )
}
