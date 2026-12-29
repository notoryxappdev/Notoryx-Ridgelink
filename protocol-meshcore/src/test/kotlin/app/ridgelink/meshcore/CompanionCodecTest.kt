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
        frame[33] = 2
        "Overlook".toByteArray().copyInto(frame, 100)
        CompanionCodec.putInt(frame, 136, 44_970_000)
        CompanionCodec.putInt(frame, 140, -93_070_000)
        val contact = (CompanionCodec.parse(frame) as CompanionFrame.Contact).contact
        assertEquals("Overlook", contact.name)
        assertEquals(44.97, contact.latitude, 0.0001)
        assertEquals(2, contact.type)
    }

    @Test
    fun fixedWidthNamesStopAtTheFirstNulAndIgnoreTrailingJunk() {
        val junk = byteArrayOf(
            'I'.code.toByte(), 'Z'.code.toByte(), 'D'.code.toByte(),
            0xFF.toByte(), 0xFE.toByte(), '6'.code.toByte(),
        )
        fun nameField(text: String): ByteArray {
            val field = ByteArray(32) { 0x5A }
            text.toByteArray().copyInto(field)
            field[text.length] = 0
            junk.copyInto(field, text.length + 1)
            return field
        }

        val publicChannel = ByteArray(50)
        publicChannel[0] = CompanionCodec.RESP_CHANNEL_INFO.toByte()
        publicChannel[1] = 0
        nameField("Public").copyInto(publicChannel, 2)
        ByteArray(16) { 0x11 }.copyInto(publicChannel, 34)
        val testing = ByteArray(50)
        testing[0] = CompanionCodec.RESP_CHANNEL_INFO.toByte()
        testing[1] = 1
        nameField("#testing").copyInto(testing, 2)
        ByteArray(16) { 0x22 }.copyInto(testing, 34)

        val publicParsed = (CompanionCodec.parse(publicChannel) as CompanionFrame.Channel).channel
        val testingParsed = (CompanionCodec.parse(testing) as CompanionFrame.Channel).channel
        assertEquals("Public", publicParsed.name)
        assertEquals("#testing", testingParsed.name)
        assertTrue(publicParsed.secret.contentEquals(ByteArray(16) { 0x11 }))
        assertFalse(publicParsed.name.contains("IZD"))
        assertFalse(testingParsed.name.contains("IZD"))

        val contact = ByteArray(148)
        contact[0] = CompanionCodec.RESP_CONTACT.toByte()
        ByteArray(32) { 3 }.copyInto(contact, 1)
        nameField("Overlook").copyInto(contact, 100)
        assertEquals("Overlook", (CompanionCodec.parse(contact) as CompanionFrame.Contact).contact.name)

        val self = ByteArray(58 + 16)
        self[0] = CompanionCodec.RESP_SELF_INFO.toByte()
        "Core".toByteArray().copyInto(self, 58)
        self[62] = 0
        junk.copyInto(self, 63)
        assertEquals("Core", (CompanionCodec.parse(self) as CompanionFrame.SelfInfo).info.name)

        val device = ByteArray(80)
        device[0] = CompanionCodec.RESP_DEVICE_INFO.toByte()
        device[1] = 3
        device[3] = 8
        "Heltec".toByteArray().copyInto(device, 20)
        device[26] = 0
        junk.copyInto(device, 27)
        "1.12.0".toByteArray().copyInto(device, 60)
        device[66] = 0
        junk.copyInto(device, 67)
        val info = (CompanionCodec.parse(device) as CompanionFrame.DeviceInfo).info
        assertEquals("Heltec", info.model)
        assertEquals("1.12.0", info.version)
    }
}
