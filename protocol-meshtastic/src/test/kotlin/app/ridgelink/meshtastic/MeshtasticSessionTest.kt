package app.ridgelink.meshtastic

import app.ridgelink.core.model.broadcastNodeNum
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeshtasticSessionTest {
    @Test
    fun handshakeLoadsNodesConfigAndChannels() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        assertTrue(session.ready.value)
        assertEquals(0x51D6E001L, session.myNodeNum.value)
        assertTrue(session.nodes.value.size >= 4)
        assertEquals("US", session.config.value.regionCode)
        assertEquals("LONG_FAST", session.config.value.modemPreset)
        assertTrue(session.config.value.channels.any { it.name == "LongFast" })
        session.stop()
        radio.disconnect()
    }

    @Test
    fun sendTextIsEchoedBySampleRadio() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        val received = async { session.events.first { it is MeshEvent.TextReceived && (it as MeshEvent.TextReceived).text == "ping" } }
        session.sendText(broadcastNodeNum(), 0, "ping")
        advanceUntilIdle()
        val event = received.await() as MeshEvent.TextReceived
        assertEquals("ping", event.text)
        session.stop()
    }

    @Test
    fun setOwnerUpdatesSnapshot() = runTest {
        val scope = TestScope(testScheduler)
        val radio = SampleRadio(scope)
        radio.connect()
        val session = MeshtasticSession(radio, scope)
        session.start()
        advanceUntilIdle()
        session.setOwner("Field Kit", "FKIT")
        advanceUntilIdle()
        assertEquals("Field Kit", session.config.value.ownerLongName)
        assertEquals("FKIT", session.config.value.ownerShortName)
        session.stop()
    }
}
