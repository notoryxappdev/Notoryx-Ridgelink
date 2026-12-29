package app.ridgelink.meshcore

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeshCoreSessionTest {
    @Test
    fun sampleCompanionHandshakeLoadsContactsAndChannel() = runTest {
        val radio = SampleCompanion()
        radio.connect()
        val session = MeshCoreSession(radio, this)
        session.start()
        advanceUntilIdle()
        assertTrue(session.ready.value)
        assertEquals("Ridgelink Core", session.selfName)
        assertTrue(session.nodes.value.values.any { it.longName == "Hilltop" })
        assertTrue(session.channels.value.any { it.name == "Public" })
        session.stop()
        radio.disconnect()
    }

    @Test
    fun sampleCompanionDeliversQueuedChannelMessage() = runTest {
        val radio = SampleCompanion()
        radio.connect()
        val session = MeshCoreSession(radio, this)
        val incoming = async {
            session.events.first { it is MeshCoreEvent.TextReceived } as MeshCoreEvent.TextReceived
        }
        session.start()
        advanceUntilIdle()
        val event = incoming.await()
        assertTrue(event.text.contains("MeshCore sample channel"))
        session.stop()
    }

    @Test
    fun directSendReceivesAck() = runTest {
        val radio = SampleCompanion()
        radio.connect()
        val session = MeshCoreSession(radio, this)
        session.start()
        advanceUntilIdle()
        val peer = session.nodes.value.values.first { !it.isLocal }
        val ack = async { session.events.first { it is MeshCoreEvent.DeliveryUpdated } as MeshCoreEvent.DeliveryUpdated }
        val hash = session.sendDirect(peer.nodeNum, "ping")
        advanceUntilIdle()
        val delivered = ack.await()
        assertEquals(hash, delivered.ackHash)
        assertTrue(delivered.success)
        session.stop()
    }
}
