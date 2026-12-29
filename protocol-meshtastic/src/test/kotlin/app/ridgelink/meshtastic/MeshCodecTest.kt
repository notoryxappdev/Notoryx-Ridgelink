package app.ridgelink.meshtastic

import org.meshtastic.proto.ChannelProtos
import org.meshtastic.proto.ConfigProtos
import org.meshtastic.proto.MeshProtos
import org.meshtastic.proto.Portnums
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshCodecTest {
    @Test
    fun wantConfigRoundTrip() {
        val encoded = MeshCodec.encodeToRadio(MeshCodec.wantConfig(MeshCodec.CONFIG_NONCE))
        val decoded = MeshCodec.decodeToRadio(encoded)
        assertEquals(MeshCodec.CONFIG_NONCE, decoded.wantConfigId)
    }

    @Test
    fun heartbeatRoundTrip() {
        val decoded = MeshCodec.decodeToRadio(MeshCodec.encodeToRadio(MeshCodec.heartbeat(42)))
        assertTrue(decoded.hasHeartbeat())
        assertEquals(42, decoded.heartbeat.nonce)
    }

    @Test
    fun textPacketRoundTrip() {
        val toRadio = MeshCodec.textPacket(
            from = 0x51D6E001,
            to = MeshCodec.BROADCAST,
            channel = 0,
            text = "hello mesh",
            packetId = 99,
        )
        val decoded = MeshCodec.decodeToRadio(MeshCodec.encodeToRadio(toRadio))
        assertTrue(decoded.hasPacket())
        val packet = decoded.packet
        assertEquals(0x51D6E001, packet.from)
        assertEquals(MeshCodec.BROADCAST, packet.to)
        assertEquals(Portnums.PortNum.TEXT_MESSAGE_APP, packet.decoded.portnum)
        assertEquals("hello mesh", MeshCodec.utf8(packet.decoded.payload))
        assertEquals(99, packet.id)
        assertTrue(packet.wantAck)
    }

    @Test
    fun redactorReplacesTextPayload() {
        val encoded = MeshCodec.encodeToRadio(
            MeshCodec.textPacket(1, MeshCodec.BROADCAST, 0, "secret text", 7),
        )
        val redacted = MeshtasticFrameRedactor.redact(encoded)
        val decoded = MeshCodec.decodeToRadio(redacted)
        assertEquals("[redacted]", MeshCodec.utf8(decoded.packet.decoded.payload))
        assertFalse(MeshCodec.utf8(decoded.packet.decoded.payload).contains("secret"))
    }

    @Test
    fun fromRadioNodeInfoRoundTrip() {
        val node = MeshProtos.NodeInfo.newBuilder()
            .setNum(42)
            .setSnr(5.5f)
            .setLastHeard(1_700_000_000)
            .setUser(
                MeshProtos.User.newBuilder()
                    .setId("!0000002a")
                    .setLongName("Test Node")
                    .setShortName("TEST")
                    .build(),
            )
            .setPosition(
                MeshProtos.Position.newBuilder()
                    .setLatitudeI(449537000)
                    .setLongitudeI(-930900000)
                    .build(),
            )
            .build()
        val fromRadio = MeshProtos.FromRadio.newBuilder().setNodeInfo(node).build()
        val decoded = MeshCodec.decodeFromRadio(MeshCodec.encodeFromRadio(fromRadio))
        assertTrue(decoded.hasNodeInfo())
        val mapped = MeshMapper.nodeFromInfo(decoded.nodeInfo, localNodeNum = 1)
        assertEquals(42, mapped.nodeNum)
        assertEquals("Test Node", mapped.longName)

        val padded = MeshProtos.NodeInfo.newBuilder()
            .setNum(42)
            .setUser(
                MeshProtos.User.newBuilder()
                    .setId("!0000002a")
                    .setLongName("Test Node\u0000IZD leftover")
                    .setShortName("TN\u0000XX")
                    .build(),
            )
            .build()
        val cleaned = MeshMapper.nodeFromInfo(padded, localNodeNum = 1)
        assertEquals("Test Node", cleaned.longName)
        assertEquals("TN", cleaned.shortName)

        val channel = ChannelProtos.Channel.newBuilder()
            .setIndex(1)
            .setSettings(ChannelProtos.ChannelSettings.newBuilder().setName("Ridge\u0000junk").build())
            .build()
        assertEquals("Ridge", MeshMapper.channelOf(channel).name)
        assertEquals(5.5f, mapped.snr)
        assertEquals(44.9537, mapped.position!!.latitude, 0.0000001)
        assertEquals(-93.0900, mapped.position!!.longitude, 0.0000001)
    }

    @Test
    fun loraConfigRoundTrip() {
        val config = ConfigProtos.Config.newBuilder()
            .setLora(
                ConfigProtos.Config.LoRaConfig.newBuilder()
                    .setRegion(ConfigProtos.Config.LoRaConfig.RegionCode.US)
                    .setModemPreset(ConfigProtos.Config.LoRaConfig.ModemPreset.LONG_FAST)
                    .setHopLimit(3)
                    .setUsePreset(true)
                    .build(),
            )
            .build()
        val fromRadio = MeshProtos.FromRadio.newBuilder().setConfig(config).build()
        val decoded = MeshCodec.decodeFromRadio(MeshCodec.encodeFromRadio(fromRadio))
        assertTrue(decoded.config.hasLora())
        assertEquals(ConfigProtos.Config.LoRaConfig.RegionCode.US, decoded.config.lora.region)
        assertEquals(ConfigProtos.Config.LoRaConfig.ModemPreset.LONG_FAST, decoded.config.lora.modemPreset)
        assertEquals(3, decoded.config.lora.hopLimit)
    }

    @Test
    fun adminSetOwnerRoundTrip() {
        val admin = MeshCodec.setOwner("Ridge Base", "RDGE", byteArrayOf(1, 2, 3, 4))
        val toRadio = MeshCodec.adminPacket(1, 1, 7, admin)
        val decoded = MeshCodec.decodeToRadio(MeshCodec.encodeToRadio(toRadio))
        val parsed = MeshCodec.decodeAdmin(decoded.packet.decoded.payload)
        assertEquals("Ridge Base", parsed.setOwner.longName)
        assertEquals("RDGE", parsed.setOwner.shortName)
        assertEquals(4, parsed.sessionPasskey.size())
    }

    @Test
    fun blePayloadsStayWithinMtuBudget() {
        val packet = MeshCodec.textPacket(1, MeshCodec.BROADCAST, 0, "x".repeat(200), 1)
        val bytes = MeshCodec.encodeToRadio(packet)
        assertTrue(bytes.size <= 512, "BLE PhoneAPI frames must fit in 512 bytes, was ${bytes.size}")
    }
}
