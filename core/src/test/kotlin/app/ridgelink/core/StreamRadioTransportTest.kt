package app.ridgelink.core

import app.ridgelink.core.protocol.StreamFramer
import app.ridgelink.core.transport.MemoryPipePair
import app.ridgelink.core.transport.StreamRadioTransport
import app.ridgelink.core.transport.TransportKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class StreamRadioTransportTest {
    @Test
    fun memoryPipeCarriesFramedPayloadsBothWays() = runTest(UnconfinedTestDispatcher()) {
        val pair = MemoryPipePair(this)
        val client = StreamRadioTransport(pair.sideA, TransportKind.USB, this)
        val decoder = StreamFramer.Decoder()
        pair.sideB.open()
        pair.sideB.startReader(
            onBytes = { chunk ->
                decoder.offer(chunk).frames.forEach { frame ->
                    launch { pair.sideB.write(StreamFramer.encode(frame.reversedArray())) }
                }
            },
            onClosed = {},
        )
        client.connect()
        yield()
        val incoming = async { client.incoming.first() }
        client.write(byteArrayOf(1, 2, 3, 4))
        yield()
        assertContentEquals(byteArrayOf(4, 3, 2, 1), incoming.await())
        client.disconnect()
        pair.sideB.close()
        assertEquals(app.ridgelink.core.transport.TransportState.IDLE, client.state.value)
    }
}
