package app.ridgelink.core

import app.ridgelink.core.protocol.StreamFramer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamFramerTest {
    @Test
    fun encodeWritesMagicAndBigEndianLength() {
        val payload = byteArrayOf(0x08, 0x01, 0x10, 0x02)
        val framed = StreamFramer.encode(payload)
        assertEquals(0x94, framed[0].toInt() and 0xFF)
        assertEquals(0xC3, framed[1].toInt() and 0xFF)
        assertEquals(0x00, framed[2].toInt() and 0xFF)
        assertEquals(0x04, framed[3].toInt() and 0xFF)
        assertContentEquals(payload, framed.copyOfRange(4, framed.size))
    }

    @Test
    fun decoderRoundTripsAndSkipsDebugText() {
        val decoder = StreamFramer.Decoder()
        val first = StreamFramer.encode(byteArrayOf(1, 2, 3))
        val second = StreamFramer.encode(byteArrayOf(9, 8))
        val noise = "boot log\n".toByteArray()
        val result = decoder.offer(noise + first + second)
        assertEquals(2, result.frames.size)
        assertContentEquals(byteArrayOf(1, 2, 3), result.frames[0])
        assertContentEquals(byteArrayOf(9, 8), result.frames[1])
        assertTrue(result.debugText.contains("boot log"))
    }

    @Test
    fun decoderResyncsAfterBogusLength() {
        val decoder = StreamFramer.Decoder()
        val bogus = byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0x03, 0x00)
        val good = StreamFramer.encode(byteArrayOf(0x55))
        val result = decoder.offer(bogus + good)
        assertEquals(1, result.frames.size)
        assertContentEquals(byteArrayOf(0x55), result.frames[0])
    }

    @Test
    fun decoderHandlesSplitReads() {
        val decoder = StreamFramer.Decoder()
        val framed = StreamFramer.encode(byteArrayOf(7, 7, 7, 7, 7))
        val first = decoder.offer(framed.copyOfRange(0, 3))
        assertTrue(first.frames.isEmpty())
        val second = decoder.offer(framed.copyOfRange(3, framed.size))
        assertEquals(1, second.frames.size)
        assertContentEquals(byteArrayOf(7, 7, 7, 7, 7), second.frames[0])
    }
}
