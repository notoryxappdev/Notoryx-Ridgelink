package app.ridgelink.meshtastic

import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.broadcastNodeNum
import app.ridgelink.core.protocol.StreamFramer
import app.ridgelink.core.transport.MemoryPipePair
import app.ridgelink.core.transport.StreamRadioTransport
import app.ridgelink.core.transport.TcpBytePipe
import app.ridgelink.core.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class Phase2SessionTest {
    @Test
    fun handshakeLoadsDevicePowerNetworkDisplayAndBluetooth() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        assertEquals("CLIENT", session.config.value.deviceRole)
        assertEquals("ENABLED", session.config.value.gpsMode)
        assertEquals(false, session.config.value.powerSaving)
        assertEquals(60, session.config.value.screenOnSecs)
        assertEquals(true, session.config.value.bluetoothEnabled)
        assertEquals(123456, session.config.value.bluetoothPin)
        session.stop()
    }

    @Test
    fun configWritesRoundTripThroughSampleRadio() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        session.setDeviceRole("ROUTER")
        session.setGpsMode("DISABLED")
        session.setPowerSaving(true)
        session.setNetwork(true, "ridge-ap", "secret")
        session.setScreenOnSecs(15)
        session.setBluetooth(true, 654321)
        session.setMqttEnabled(true)
        session.setTelemetryInterval(300)
        advanceUntilIdle()
        assertEquals("ROUTER", session.config.value.deviceRole)
        assertEquals("DISABLED", session.config.value.gpsMode)
        assertTrue(session.config.value.powerSaving)
        assertEquals("ridge-ap", session.config.value.wifiSsid)
        assertEquals(15, session.config.value.screenOnSecs)
        assertEquals(654321, session.config.value.bluetoothPin)
        assertTrue(session.config.value.mqttEnabled)
        assertEquals(300, session.config.value.telemetryIntervalSecs)
        session.stop()
    }

    @Test
    fun tracerouteReturnsSampleHops() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        val result = async { session.events.first { it is MeshEvent.TracerouteUpdated } as MeshEvent.TracerouteUpdated }
        session.sendTraceroute(0xA11CE001)
        advanceUntilIdle()
        val hops = result.await().result
        assertTrue(hops.towards.isNotEmpty())
        assertEquals(6.0f, hops.towards.first().snr)
        session.stop()
    }

    @Test
    fun sampleRadioNaksPleaseRetryOnce() = runTest {
        val radio = SampleRadio(this)
        radio.connect()
        val session = MeshtasticSession(radio, this)
        session.start()
        advanceUntilIdle()
        val first = async { session.events.first { it is MeshEvent.DeliveryUpdated } as MeshEvent.DeliveryUpdated }
        session.sendText(broadcastNodeNum(), 0, "please-retry")
        advanceUntilIdle()
        assertEquals(false, first.await().success)
        val second = async { session.events.first { it is MeshEvent.DeliveryUpdated && (it as MeshEvent.DeliveryUpdated).success } }
        session.sendText(broadcastNodeNum(), 0, "please-retry")
        advanceUntilIdle()
        assertTrue((second.await() as MeshEvent.DeliveryUpdated).success)
        session.stop()
    }

    @Test
    fun channelShareUrlRoundTrip() {
        val channels = listOf(
            MeshChannel(0, "LongFast", ChannelRole.PRIMARY, byteArrayOf(1)),
            MeshChannel(1, "RidgeOps", ChannelRole.SECONDARY, ByteArray(16) { 3 }),
        )
        val lora = org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.newBuilder()
            .setRegion(org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.RegionCode.US)
            .setModemPreset(org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.ModemPreset.LONG_FAST)
            .setHopLimit(3)
            .setUsePreset(true)
            .build()
        val url = ChannelShare.encode(channels, lora)
        assertTrue(url.startsWith("https://meshtastic.org/e/#"))
        val decoded = ChannelShare.decode(url)
        assertEquals("LongFast", decoded.channels[0].name)
        assertEquals("RidgeOps", decoded.channels[1].name)
        assertEquals(org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.RegionCode.US, decoded.lora.region)
    }

    @Test
    fun fakeUsbMemoryPipeCompletesHandshake() = runTest {
        val pair = MemoryPipePair(this)
        val sample = SampleRadio(this)
        sample.connect()
        val bridge = bridgeSample(this, pair.sideB, sample)
        val transport = StreamRadioTransport(pair.sideA, TransportKind.USB, this)
        transport.connect()
        val session = MeshtasticSession(transport, this)
        session.start()
        advanceUntilIdle()
        assertTrue(session.ready.value)
        assertEquals(0x51D6E001L, session.myNodeNum.value)
        session.stop()
        transport.disconnect()
        pair.sideB.close()
        bridge.cancel()
    }

    @Test
    fun fakeTcpLoopbackCompletesHandshake() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        val scope = CoroutineScope(Dispatchers.IO)
        val sample = SampleRadio(scope)
        sample.connect()
        val accept = scope.launch {
            val socket = server.accept()
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val decoder = StreamFramer.Decoder()
            launch {
                sample.incoming.collect { payload ->
                    output.write(StreamFramer.encode(payload))
                    output.flush()
                }
            }
            val buf = ByteArray(512)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                decoder.offer(buf.copyOf(n)).frames.forEach { sample.write(it) }
            }
        }
        val transport = StreamRadioTransport(
            TcpBytePipe("127.0.0.1", port, scope),
            TransportKind.TCP,
            scope,
        )
        transport.connect()
        val session = MeshtasticSession(transport, scope)
        session.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (!session.ready.value && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(50)
        }
        assertTrue(session.ready.value)
        session.stop()
        transport.disconnect()
        server.close()
        accept.cancel()
    }

    private fun bridgeSample(
        scope: CoroutineScope,
        pipe: app.ridgelink.core.transport.BytePipe,
        sample: SampleRadio,
    ) = scope.launch {
        val decoder = StreamFramer.Decoder()
        pipe.open()
        pipe.startReader(
            onBytes = { chunk ->
                decoder.offer(chunk).frames.forEach { frame ->
                    scope.launch { sample.write(frame) }
                }
            },
            onClosed = {},
        )
        sample.incoming.collect { payload ->
            pipe.write(StreamFramer.encode(payload))
        }
    }
}
