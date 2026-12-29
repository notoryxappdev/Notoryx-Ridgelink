package app.ridgelink.reticulum

enum class RnsPacketType(val bits: Int) { DATA(0), ANNOUNCE(1), LINKREQUEST(2), PROOF(3) }
enum class RnsDestinationType(val bits: Int) { SINGLE(0), GROUP(1), PLAIN(2), LINK(3) }

data class ReticulumPacket(
    val packetType: RnsPacketType,
    val destinationType: RnsDestinationType,
    val destinationHash: ByteArray,
    val context: Int,
    val data: ByteArray,
    val hops: Int = 0,
) {
    fun pack(): ByteArray {
        val flags = (destinationType.bits shl 2) or packetType.bits
        val out = ByteArray(19 + data.size)
        out[0] = flags.toByte()
        out[1] = hops.toByte()
        destinationHash.copyOf(16).copyInto(out, 2)
        out[18] = context.toByte()
        data.copyInto(out, 19)
        return out
    }

    companion object {
        fun unpack(raw: ByteArray): ReticulumPacket {
            require(raw.size >= 19) { "Reticulum packet is too short" }
            val flags = raw[0].toInt() and 0xFF
            val packetType = RnsPacketType.entries.first { it.bits == (flags and 0x03) }
            val destType = RnsDestinationType.entries.first { it.bits == ((flags shr 2) and 0x03) }
            return ReticulumPacket(
                packetType = packetType,
                destinationType = destType,
                destinationHash = raw.copyOfRange(2, 18),
                context = raw[18].toInt() and 0xFF,
                data = raw.copyOfRange(19, raw.size),
                hops = raw[1].toInt() and 0xFF,
            )
        }

        fun announce(identity: ReticulumIdentity, destinationHash: ByteArray, appData: ByteArray = ByteArray(0)): ReticulumPacket {
            val randomHash = ReticulumIdentity.sha256(identity.hash + System.currentTimeMillis().toString().toByteArray()).copyOf(10)
            val nameHash = ReticulumIdentity.sha256("lxmf.delivery".toByteArray()).copyOf(10)
            val signed = destinationHash + identity.publicKey + nameHash + randomHash + appData
            val signature = identity.sign(signed)
            return ReticulumPacket(
                packetType = RnsPacketType.ANNOUNCE,
                destinationType = RnsDestinationType.SINGLE,
                destinationHash = destinationHash,
                context = 0,
                data = identity.publicKey + nameHash + randomHash + signature + appData,
            )
        }
    }
}

data class LxmfMessage(
    val destinationHash: ByteArray,
    val sourceHash: ByteArray,
    val timestamp: Double,
    val title: String,
    val content: String,
)

object LxmfCodec {
    fun pack(identity: ReticulumIdentity, destinationHash: ByteArray, title: String, content: String, timestamp: Double = System.currentTimeMillis() / 1000.0): ByteArray {
        val payload = MsgPack.packMessage(timestamp, title, content)
        val hashed = destinationHash + identity.hash + payload
        val signature = identity.sign(hashed)
        return destinationHash + identity.hash + signature + payload
    }

    fun unpack(bytes: ByteArray): LxmfMessage {
        require(bytes.size >= 96) { "LXMF message is too short" }
        val dest = bytes.copyOfRange(0, 16)
        val source = bytes.copyOfRange(16, 32)
        val payload = bytes.copyOfRange(96, bytes.size)
        val unpacked = MsgPack.unpackMessage(payload)
        return LxmfMessage(dest, source, unpacked.first, unpacked.second, unpacked.third)
    }
}

internal object MsgPack {
    fun packMessage(timestamp: Double, title: String, content: String): ByteArray {
        val out = ArrayList<Byte>()
        out += 0x94.toByte() // array of 4
        packFloat64(out, timestamp)
        packString(out, title)
        packString(out, content)
        out += 0x80.toByte() // empty map
        return out.toByteArray()
    }

    fun unpackMessage(bytes: ByteArray): Triple<Double, String, String> {
        var i = 0
        require(bytes[i].toInt() and 0xFF == 0x94) { "LXMF payload is not a 4-element array" }
        i += 1
        val ts = readFloat64(bytes, i).also { i += 9 }
        val title = readString(bytes, i).also { i += it.second }.first
        val content = readString(bytes, i).first
        return Triple(ts, title, content)
    }

    private fun packFloat64(out: ArrayList<Byte>, value: Double) {
        out += 0xCB.toByte()
        val bits = value.toBits()
        for (shift in 56 downTo 0 step 8) out += ((bits ushr shift) and 0xFF).toByte()
    }

    private fun packString(out: ArrayList<Byte>, value: String) {
        val data = value.toByteArray()
        when {
            data.size < 32 -> out += (0xA0 or data.size).toByte()
            data.size < 256 -> {
                out += 0xD9.toByte()
                out += data.size.toByte()
            }
            else -> {
                out += 0xDA.toByte()
                out += ((data.size shr 8) and 0xFF).toByte()
                out += (data.size and 0xFF).toByte()
            }
        }
        data.forEach { out += it }
    }

    private fun readFloat64(bytes: ByteArray, offset: Int): Double {
        require(bytes[offset].toInt() and 0xFF == 0xCB)
        var bits = 0L
        for (i in 1..8) bits = (bits shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return Double.fromBits(bits)
    }

    private fun readString(bytes: ByteArray, offset: Int): Pair<String, Int> {
        val marker = bytes[offset].toInt() and 0xFF
        val (len, header) = when {
            marker in 0xA0..0xBF -> (marker and 0x1F) to 1
            marker == 0xD9 -> (bytes[offset + 1].toInt() and 0xFF) to 2
            marker == 0xDA -> (((bytes[offset + 1].toInt() and 0xFF) shl 8) or (bytes[offset + 2].toInt() and 0xFF)) to 3
            else -> error("Unsupported msgpack string marker $marker")
        }
        val start = offset + header
        return bytes.copyOfRange(start, start + len).decodeToString() to (header + len)
    }
}
