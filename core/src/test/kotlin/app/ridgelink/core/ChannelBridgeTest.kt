package app.ridgelink.core

import app.ridgelink.core.bridge.BridgePair
import app.ridgelink.core.bridge.ChannelBridge
import app.ridgelink.core.model.RadioProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelBridgeTest {
    @Test
    fun relaysBothWaysWithSenderPrefix() {
        val bridge = ChannelBridge()
        bridge.setPairs(listOf(BridgePair(0, 0)))
        bridge.setEnabled(true)
        val toCore = bridge.onChannelMessage(RadioProtocol.MESHTASTIC, 0, "W7TH", "ridge check", bothConnected = true)
        assertNotNull(toCore)
        assertEquals(RadioProtocol.MESHCORE, toCore.destination)
        assertEquals("[W7TH] ridge check", toCore.text)

        val toMesh = bridge.onChannelMessage(RadioProtocol.MESHCORE, 0, "Hilltop", "copy", bothConnected = true)
        assertNotNull(toMesh)
        assertEquals(RadioProtocol.MESHTASTIC, toMesh.destination)
        assertEquals("[Hilltop] copy", toMesh.text)
    }

    @Test
    fun dropsDuplicatesAndBridgedLoops() {
        var now = 1_000L
        val bridge = ChannelBridge(clockMs = { now })
        bridge.setPairs(listOf(BridgePair(1, 2)))
        bridge.setEnabled(true)
        assertNotNull(bridge.onChannelMessage(RadioProtocol.MESHTASTIC, 1, "OVER", "same", true))
        assertNull(bridge.onChannelMessage(RadioProtocol.MESHTASTIC, 1, "OVER", "same", true))
        assertEquals(1, bridge.droppedDuplicates)

        val loop = bridge.onChannelMessage(RadioProtocol.MESHCORE, 2, "Ridgelink", "[OVER] same", true)
        assertNull(loop)
        assertTrue(bridge.droppedLoops >= 1)
    }

    @Test
    fun staysIdleUntilBothRadiosAreConnected() {
        val bridge = ChannelBridge()
        bridge.setPairs(listOf(BridgePair(0, 0)))
        bridge.setEnabled(true)
        assertNull(bridge.onChannelMessage(RadioProtocol.MESHTASTIC, 0, "A", "hello", bothConnected = false))
        assertEquals(false, bridge.status(bothConnected = false).enabled)
    }
}
