package app.ridgelink.meshcore

import app.ridgelink.core.transport.MemoryPipePair
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeshCoreUsbTransportTest {
    @Test
    fun usbFramedSampleCompanionHandshake() = runTest {
        val pair = MemoryPipePair(this)
        val sample = SampleCompanion()
        sample.connect()
        val decoder = MeshCoreUsbFramer.Decoder(MeshCoreUsbFramer.HOST_TO_NODE)
        val bridge = launch {
            pair.sideB.open()
            pair.sideB.startReader(
                onBytes = { chunk ->
                    decoder.offer(chunk).forEach { frame ->
                        launch { sample.write(frame) }
                    }
                },
                onClosed = {},
            )
            sample.incoming.collect { payload ->
                pair.sideB.write(MeshCoreUsbFramer.encodeNode(payload))
            }
        }
        val transport = MeshCoreUsbTransport(pair.sideA, this)
        transport.connect()
        val session = MeshCoreSession(transport, this)
        session.start()
        advanceUntilIdle()
        assertTrue(session.ready.value)
        assertEquals("Ridgelink Core", session.selfName)
        assertTrue(session.channels.value.any { it.name == "Public" })
        session.stop()
        transport.disconnect()
        pair.sideB.close()
        bridge.cancel()
    }
}
