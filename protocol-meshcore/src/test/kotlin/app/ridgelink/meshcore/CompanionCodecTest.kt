package app.ridgelink.meshcore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompanionCodecTest {
    @Test
    fun channelSendFrameMatchesPublicLayout() {
        val frame = CompanionCodec.sendChannel(1, "Hello", 1_234_567_890)
        assertEquals(0x03, frame[0].toInt() and 0xFF)
        assertEquals(0x00, frame[1].toInt() and 0xFF)
        assertEquals(1, frame[2].toInt() and 0xFF)
        assertEquals(1_234_567_890, CompanionCodec.getInt(frame, 3))
        assertEquals("Hello", frame.copyOfRange(7, frame.size).toString(Charsets.UTF_8))
        val redacted = MeshCoreFrameRedactor.redact(frame)
        assertEquals("[redacted]", redacted.copyOfRange(7, redacted.size).toString(Charsets.UTF_8))
        assertFalse(redacted.toString(Charsets.UTF_8).contains("Hello"))
    }

    @Test
    fun directSendUsesSixBytePrefix() {
        val prefix = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
        val frame = CompanionCodec.sendDirect(prefix, "Hi", 42, attempt = 1)
        assertEquals(0x02, frame[0].toInt() and 0xFF)
        assertEquals(1, frame[2].toInt() and 0xFF)
        assertEquals(42, CompanionCodec.getInt(frame, 3))
        assertTrue(frame.copyOfRange(7, 13).contentEquals(byteArrayOf(1, 2, 3, 4, 5, 6)))
        assertEquals("Hi", frame.copyOfRange(13, frame.size).toString(Charsets.UTF_8))
    }

    @Test
    fun usbFramingRoundTrip() {
        val payload = CompanionCodec.appStart("Ridgelink")
        val encoded = MeshCoreUsbFramer.encodeHost(payload)
        assertEquals('<'.code, encoded[0].toInt())
        assertEquals(payload.size, (encoded[1].toInt() and 0xFF) or ((encoded[2].toInt() and 0xFF) shl 8))
        val decoder = MeshCoreUsbFramer.Decoder(MeshCoreUsbFramer.HOST_TO_NODE)
        val frames = decoder.offer(byteArrayOf(0x00) + encoded)
        assertEquals(1, frames.size)
        assertTrue(frames[0].contentEquals(payload))
    }

    @Test
    fun parsesSelfInfoAndChannelMessage() {
        val self = ByteArray(58 + 4)
        self[0] = CompanionCodec.RESP_SELF_INFO.toByte()
        self[2] = 20
        ByteArray(32) { 9 }.copyInto(self, 4)
        CompanionCodec.putInt(self, 36, 44_953_700)
        CompanionCodec.putInt(self, 40, -93_090_000)
        "Core".toByteArray().copyInto(self, 58)
        val parsed = CompanionCodec.parse(self) as CompanionFrame.SelfInfo
        assertEquals("Core", parsed.info.name)
        assertEquals(44.9537, parsed.info.latitude, 0.0001)

        val text = "Hilltop: hello".toByteArray()
        val msg = ByteArray(8 + text.size)
        msg[0] = CompanionCodec.RESP_CHANNEL_MSG.toByte()
        msg[1] = 0
        CompanionCodec.putInt(msg, 4, 100)
        text.copyInto(msg, 8)
        val channel = CompanionCodec.parse(msg) as CompanionFrame.ChannelMessage
        assertEquals("Hilltop: hello", channel.message.text)
        assertEquals(0, channel.message.channelIndex)
    }

    @Test
    fun parsesContactRecord() {
        val frame = ByteArray(148)
        frame[0] = CompanionCodec.RESP_CONTACT.toByte()
        ByteArray(32) { (it + 3).toByte() }.copyInto(frame, 1)
        "Overlook".toByteArray().copyInto(frame, 100)
        CompanionCodec.putInt(frame, 136, 44_970_000)
        CompanionCodec.putInt(frame, 140, -93_070_000)
        val contact = (CompanionCodec.parse(frame) as CompanionFrame.Contact).contact
        assertEquals("Overlook", contact.name)
        assertEquals(44.97, contact.latitude, 0.0001)
    }
}
