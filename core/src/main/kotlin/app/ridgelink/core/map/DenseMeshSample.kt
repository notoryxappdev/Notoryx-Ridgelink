package app.ridgelink.core.map

import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol
import kotlin.math.cos
import kotlin.math.sin

/**
 * About 100 positioned nodes packed around central Connecticut, used by
 * map previews and clustering tests.
 */
object DenseMeshSample {
    const val CENTER_LAT = 41.6032
    const val CENTER_LON = -72.7270

    fun nodes(nowEpochSec: Long = 1_735_430_000L): List<MeshNode> {
        val nodes = ArrayList<MeshNode>(104)
        nodes += MeshNode(
            nodeNum = 0xC7000001,
            userId = "ct-local",
            longName = "Ridgelink CT",
            shortName = "RLCT",
            lastHeardEpochSec = nowEpochSec,
            snr = null,
            rssi = null,
            batteryPercent = 91,
            voltage = 4.05f,
            hopsAway = 0,
            position = GeoPoint(CENTER_LAT, CENTER_LON, 40),
            isLocal = true,
            protocol = RadioProtocol.MESHCORE,
            kind = NodeKind.COMPANION,
        )
        val kinds = NodeKind.entries.filter { it != NodeKind.UNKNOWN }
        repeat(99) { index ->
            val ring = 1 + index / 18
            val angle = index * 0.71
            val spread = 0.012 * ring
            val lat = CENTER_LAT + sin(angle) * spread + ((index % 5) - 2) * 0.0014
            val lon = CENTER_LON + cos(angle) * spread * 1.25 + ((index % 7) - 3) * 0.0016
            val meshCore = index % 5 != 0
            val age = when (index % 6) {
                0 -> 8 * 60
                1 -> 40 * 60
                2 -> 3 * 3_600
                3 -> 20 * 3_600
                4 -> 40 * 3_600
                else -> 90
            }
            nodes += MeshNode(
                nodeNum = 0xC7000100L + index,
                userId = "ct-%03d".format(index),
                longName = sampleName(index, kinds[index % kinds.size]),
                shortName = "N%02d".format(index),
                lastHeardEpochSec = nowEpochSec - age,
                snr = 9.5f - (index % 12),
                rssi = -78 - (index % 30),
                batteryPercent = if (index % 9 == 0) null else 40 + (index % 55),
                voltage = null,
                hopsAway = index % 4,
                position = GeoPoint(lat, lon, 20 + index % 80),
                protocol = if (meshCore) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC,
                kind = kinds[index % kinds.size],
            )
        }
        nodes += MeshNode(
            nodeNum = 0xC7000200,
            userId = "ct-nofix",
            longName = "No Fix Yet",
            shortName = "NFIX",
            lastHeardEpochSec = nowEpochSec - 30,
            snr = 1.2f,
            rssi = -99,
            batteryPercent = 63,
            voltage = null,
            hopsAway = 1,
            position = null,
            protocol = RadioProtocol.MESHCORE,
            kind = NodeKind.COMPANION,
        )
        return nodes
    }

    private fun sampleName(index: Int, kind: NodeKind): String {
        val place = listOf("Hartford", "New Haven", "Middletown", "Meriden", "Berlin", "Rocky Hill")[index % 6]
        return when (kind) {
            NodeKind.REPEATER -> "$place Ridge"
            NodeKind.ROOM -> "$place Room"
            NodeKind.SENSOR -> "$place Gauge"
            else -> "$place ${index + 1}"
        }
    }
}
