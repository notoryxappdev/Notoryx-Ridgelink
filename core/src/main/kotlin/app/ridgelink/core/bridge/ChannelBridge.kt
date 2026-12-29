package app.ridgelink.core.bridge

import app.ridgelink.core.model.RadioProtocol

data class BridgePair(
    val meshtasticChannel: Int,
    val meshCoreChannel: Int,
    val enabled: Boolean = true,
)

data class BridgeRelay(
    val destination: RadioProtocol,
    val destinationChannel: Int,
    val text: String,
    val fingerprint: String,
)

data class BridgeStatus(
    val bothConnected: Boolean = false,
    val enabled: Boolean = false,
    val armed: Boolean = false,
    val pairs: List<BridgePair> = emptyList(),
    val relayed: Int = 0,
    val droppedDuplicates: Int = 0,
    val droppedLoops: Int = 0,
    val lastEvent: String = "Bridge idle",
)

/**
 * Relays channel text between Meshtastic® and MeshCore.
 * Loop protection drops echoes of a just-relayed payload. Duplicate
 * protection drops the same sender/text pair inside a short window.
 */
class ChannelBridge(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val duplicateWindowMs: Long = 30_000,
    private val loopWindowMs: Long = 20_000,
) {
    var pairs: List<BridgePair> = emptyList()
        private set
    var enabled: Boolean = false
        private set
    var relayed: Int = 0
        private set
    var droppedDuplicates: Int = 0
        private set
    var droppedLoops: Int = 0
        private set
    var lastEvent: String = "Bridge idle"
        private set

    private val recent = ArrayDeque<Seen>()

    fun setPairs(next: List<BridgePair>) {
        pairs = next.distinctBy { it.meshtasticChannel to it.meshCoreChannel }
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        lastEvent = if (value) "Bridge enabled" else "Bridge disabled"
    }

    fun status(bothConnected: Boolean): BridgeStatus = BridgeStatus(
        bothConnected = bothConnected,
        enabled = enabled && bothConnected,
        armed = enabled,
        pairs = pairs,
        relayed = relayed,
        droppedDuplicates = droppedDuplicates,
        droppedLoops = droppedLoops,
        lastEvent = lastEvent,
    )

    fun onChannelMessage(
        source: RadioProtocol,
        channelIndex: Int,
        sender: String,
        text: String,
        bothConnected: Boolean,
    ): BridgeRelay? {
        prune()
        if (!enabled || !bothConnected) return null
        if (source != RadioProtocol.MESHTASTIC && source != RadioProtocol.MESHCORE) return null
        val pair = pairs.firstOrNull { candidate ->
            candidate.enabled && when (source) {
                RadioProtocol.MESHTASTIC -> candidate.meshtasticChannel == channelIndex
                RadioProtocol.MESHCORE -> candidate.meshCoreChannel == channelIndex
                else -> false
            }
        } ?: return null

        val body = stripPrefix(text)
        val fingerprint = fingerprint(source, channelIndex, sender, body)
        if (recent.any { it.fingerprint == fingerprint && clockMs() - it.atMs <= duplicateWindowMs }) {
            droppedDuplicates += 1
            lastEvent = "Dropped a duplicate bridge message"
            return null
        }
        if (isRecentRelay(body) || isRecentRelay(text)) {
            droppedLoops += 1
            lastEvent = "Dropped a looped bridge message"
            return null
        }

        val destination = if (source == RadioProtocol.MESHTASTIC) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC
        val destinationChannel = if (destination == RadioProtocol.MESHCORE) pair.meshCoreChannel else pair.meshtasticChannel
        val relayText = prefix(sender, body)
        remember(fingerprint, body, relay = false)
        remember(fingerprint(destination, destinationChannel, "bridge", relayText), relayText, relay = true)
        remember(fingerprint(destination, destinationChannel, "bridge", body), body, relay = true)
        relayed += 1
        lastEvent = "Relayed ${source.name.lowercase()} ch$channelIndex to ${destination.name.lowercase()} ch$destinationChannel"
        return BridgeRelay(destination, destinationChannel, relayText, fingerprint)
    }

    private fun prefix(sender: String, text: String): String {
        val name = sender.ifBlank { "unknown" }.take(24)
        return "[$name] $text"
    }

    private fun stripPrefix(text: String): String {
        val match = PREFIX.matchEntire(text.trim()) ?: return text.trim()
        return match.groupValues[2]
    }

    private fun isRecentRelay(text: String): Boolean {
        val now = clockMs()
        val body = stripPrefix(text)
        return recent.any { seen ->
            seen.relay && now - seen.atMs <= loopWindowMs && (seen.text == text || seen.text == body || stripPrefix(seen.text) == body)
        }
    }

    private fun remember(fingerprint: String, text: String, relay: Boolean) {
        recent.addLast(Seen(fingerprint, text, clockMs(), relay))
        while (recent.size > 128) recent.removeFirst()
    }

    private fun prune() {
        val now = clockMs()
        while (recent.isNotEmpty() && now - recent.first().atMs > duplicateWindowMs.coerceAtLeast(loopWindowMs)) {
            recent.removeFirst()
        }
    }

    private fun fingerprint(protocol: RadioProtocol, channel: Int, sender: String, text: String): String =
        "${protocol.name}|$channel|${sender.trim().lowercase()}|${text.trim()}"

    private data class Seen(
        val fingerprint: String,
        val text: String,
        val atMs: Long,
        val relay: Boolean,
    )

    companion object {
        private val PREFIX = Regex("^\\[([^\\]]+)]\\s+(.*)$")
    }
}
