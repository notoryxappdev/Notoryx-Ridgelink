package app.ridgelink.reticulum

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReticulumProtocolTest {
    @Test
    fun identityHashIsStableForAGeneratedKey() {
        val identity = ReticulumIdentity.generate()
        assertEquals(16, identity.hash.size)
        assertEquals(64, identity.publicKey.size)
        val signature = identity.sign("ridgelink".toByteArray())
        assertTrue(identity.verify(identity.signingPublic, "ridgelink".toByteArray(), signature))
    }

    @Test
    fun hdlcAndPacketRoundTrip() {
        val identity = ReticulumIdentity.generate()
        val dest = ReticulumIdentity.destinationHash(identity.hash, "lxmf", "delivery")
        val packet = ReticulumPacket.announce(identity, dest, "Ridgelink".toByteArray())
        val framed = ReticulumHdlc.encode(packet.pack())
        val decoded = ReticulumHdlc.Decoder().offer(framed).single()
        val unpacked = ReticulumPacket.unpack(decoded)
        assertEquals(RnsPacketType.ANNOUNCE, unpacked.packetType)
        assertTrue(unpacked.destinationHash.contentEquals(dest))
    }

    @Test
    fun lxmfPackUnpackKeepsTitleAndContent() {
        val identity = ReticulumIdentity.generate()
        val dest = ReticulumIdentity.destinationHash(identity.hash, "lxmf", "delivery")
        val packed = LxmfCodec.pack(identity, dest, "ridge", "hello mesh", 1_700_000_000.0)
        val unpacked = LxmfCodec.unpack(packed)
        assertEquals("ridge", unpacked.title)
        assertEquals("hello mesh", unpacked.content)
        assertTrue(unpacked.destinationHash.contentEquals(dest))
    }

    @Test
    fun samplePeerAnnouncesAndRepliesToLxmf() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val transport = SampleReticulum()
        val identity = ReticulumIdentity.generate()
        val session = ReticulumSession(transport, identity, scope)
        session.start()
        withTimeout(2_000) { session.peers.first { it.isNotEmpty() } }
        session.sendLxmf(transport.peerDestination, "ridge", "ping")
        val reply = withTimeout(2_000) {
            session.events.first { it is ReticulumEvent.MessageReceived } as ReticulumEvent.MessageReceived
        }
        assertTrue(reply.message.content.contains("Sample LXMF") || reply.message.content.contains("ping") || reply.message.content.contains("heard"))
        session.stop()
    }
}
