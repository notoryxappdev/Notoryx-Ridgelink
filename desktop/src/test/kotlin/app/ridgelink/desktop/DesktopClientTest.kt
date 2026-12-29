package app.ridgelink.desktop

import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.protocol.StreamFramer
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.meshtastic.MeshCodec
import app.ridgelink.meshtastic.SampleRadio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopClientTest {
    @Test
    fun sampleMeshHandshakeLoadsNodesAndChannels() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DesktopController(scope, Files.createTempDirectory("ridgelink-desktop-debug").toFile())
        try {
            controller.connectSampleMeshtastic()
            withTimeout(8_000) {
                controller.meshtasticStatus.first { it.phase == ConnectionPhase.CONNECTED }
            }
            withTimeout(4_000) {
                controller.nodes.first { it.isNotEmpty() }
            }
            assertTrue(controller.nodes.value.any { it.isLocal })
            assertTrue(controller.channels.value.isNotEmpty())
            withTimeout(4_000) {
                controller.messages.first { it.isNotEmpty() }
            }
        } finally {
            controller.disconnectAll()
            scope.cancel()
        }
    }

    @Test
    fun sampleBridgeRelaysPrefixedChannelText() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DesktopController(scope, Files.createTempDirectory("ridgelink-desktop-debug").toFile())
        try {
            controller.connectSampleMeshtastic()
            controller.connectSampleMeshCore()
            withTimeout(8_000) {
                controller.meshtasticStatus.first { it.phase == ConnectionPhase.CONNECTED }
            }
            withTimeout(8_000) {
                controller.meshCoreStatus.first { it.phase == ConnectionPhase.CONNECTED }
            }
            controller.addBridgePair(0, 0)
            controller.setBridgeEnabled(true)
            controller.sendChannel(0, "ridge ping", app.ridgelink.core.model.RadioProtocol.MESHTASTIC)
            withTimeout(4_000) {
                controller.bridgeStatus.first { it.relayed >= 1 }
            }
            withTimeout(4_000) {
                controller.messages.first { list ->
                    list.any { it.text.startsWith("[") && it.text.contains("ridge ping") }
                }
            }
        } finally {
            controller.disconnectAll()
            scope.cancel()
        }
    }

    @Test
    fun tcpLoopbackHandshakeUsesStreamFraming() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val radio = SampleRadio(scope)
        val worker = thread(name = "ridgelink-tcp-sample") {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                val decoder = StreamFramer.Decoder()
                runBlocking {
                    radio.connect()
                    val job = scope.launchCollect(radio) { frame ->
                        output.write(StreamFramer.encode(frame))
                        output.flush()
                    }
                    val buf = ByteArray(512)
                    try {
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            decoder.offer(buf.copyOf(n)).frames.forEach { payload ->
                                if (payload.isNotEmpty()) radio.write(payload)
                            }
                        }
                    } finally {
                        job.cancel()
                    }
                }
            }
        }
        val controller = DesktopController(scope, Files.createTempDirectory("ridgelink-desktop-debug").toFile())
        try {
            controller.connectTcp("127.0.0.1", port)
            withTimeout(10_000) {
                controller.meshtasticStatus.first { it.phase == ConnectionPhase.CONNECTED }
            }
            assertEquals(TransportKind.TCP.name, "TCP")
            assertTrue(controller.nodes.value.isNotEmpty())
        } finally {
            controller.disconnectAll()
            server.close()
            worker.join(1_000)
            scope.cancel()
        }
    }

    @Test
    fun serialListingAndBleAvailabilityDoNotCrash() {
        SerialSupport.listPorts()
        val ble = DesktopBle.availability()
        assertTrue(ble.message.isNotBlank())
    }

    @Test
    fun firmwareBoardDetectionAndOsmTileUrl() {
        val firmware = DesktopFirmware()
        val state = firmware.detect("HELTEC_V3", "Heltec", usbAvailable = true, bleAvailable = false)
        assertEquals("heltec-v3", state.board?.boardId)
        assertEquals("https://tile.openstreetmap.org/12/655/1582.png", OsmTiles.tileUrl(TileId(12, 655, 1582)))
        assertTrue(OsmTiles.ATTRIBUTION.contains("OpenStreetMap"))
        val want = MeshCodec.wantConfig(MeshCodec.CONFIG_NONCE)
        assertTrue(MeshCodec.encodeToRadio(want).isNotEmpty())
    }

    @Test
    fun debugLogExportStaysLocalAndRedactsByDefault() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val debugDir = Files.createTempDirectory("ridgelink-desktop-export").toFile()
        val controller = DesktopController(scope, debugDir)
        try {
            controller.connectSampleMeshtastic()
            withTimeout(8_000) {
                controller.meshtasticStatus.first { it.phase == ConnectionPhase.CONNECTED }
            }
            val zip = debugDir.resolve("export.zip")
            controller.exportDebugZip(zip)
            ZipFile(zip).use { archive ->
                val meta = archive.getInputStream(archive.getEntry("meta.txt")).bufferedReader().readText()
                val frames = archive.getInputStream(archive.getEntry("frames.log")).bufferedReader().readText()
                assertTrue(meta.contains("appVersion=0.5.3"))
                assertTrue(meta.contains("uploaded=false"))
                assertTrue(meta.contains("includeMessageText=false"))
                assertTrue(frames.contains("FRAME MESHTASTIC"))
                assertFalse(controller.includeDebugMessageText())
            }
        } finally {
            controller.disconnectAll()
            scope.cancel()
        }
    }
}

private fun CoroutineScope.launchCollect(
    radio: SampleRadio,
    onFrame: (ByteArray) -> Unit,
) = launch {
    radio.incoming.collect { onFrame(it) }
}
