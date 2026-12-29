package app.ridgelink.core.map

import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

enum class HeardWindow {
    HOUR,
    DAY,
    ALL,
}

enum class NetworkFilter {
    ALL,
    MESHCORE,
    MESHTASTIC,
}

data class MapFilter(
    val network: NetworkFilter = NetworkFilter.ALL,
    val kinds: Set<NodeKind> = emptySet(),
    val heard: HeardWindow = HeardWindow.ALL,
    val showWardrive: Boolean = true,
) {
    fun matches(node: MeshNode, nowEpochSec: Long): Boolean {
        if (node.position == null) return false
        when (network) {
            NetworkFilter.ALL -> Unit
            NetworkFilter.MESHCORE -> if (node.protocol != RadioProtocol.MESHCORE) return false
            NetworkFilter.MESHTASTIC -> if (node.protocol != RadioProtocol.MESHTASTIC) return false
        }
        if (kinds.isNotEmpty() && node.kind !in kinds) return false
        val heardAt = node.lastHeardEpochSec ?: return heard == HeardWindow.ALL
        val age = nowEpochSec - heardAt
        return when (heard) {
            HeardWindow.HOUR -> age <= 3_600
            HeardWindow.DAY -> age <= 86_400
            HeardWindow.ALL -> true
        }
    }
}

data class MapMarker(
    val node: MeshNode,
    val latitude: Double,
    val longitude: Double,
    val opacity: Float,
)

sealed class MapGlyph {
    data class Pin(val marker: MapMarker) : MapGlyph()
    data class Cluster(
        val latitude: Double,
        val longitude: Double,
        val count: Int,
        val members: List<MapMarker>,
    ) : MapGlyph()
}

object MapPresentation {
    const val LABEL_ZOOM = 13.0
    const val CLUSTER_RADIUS_PX = 46.0

    fun opacity(lastHeardEpochSec: Long?, nowEpochSec: Long, local: Boolean): Float {
        if (local) return 1f
        val heard = lastHeardEpochSec ?: return 0.38f
        val age = (nowEpochSec - heard).coerceAtLeast(0)
        return when {
            age <= 15 * 60 -> 1f
            age <= 60 * 60 -> 0.86f
            age <= 6 * 60 * 60 -> 0.64f
            age <= 24 * 60 * 60 -> 0.46f
            else -> 0.30f
        }
    }

    fun markers(nodes: List<MeshNode>, filter: MapFilter, nowEpochSec: Long): List<MapMarker> =
        nodes.mapNotNull { node ->
            val position = node.position ?: return@mapNotNull null
            if (!filter.matches(node, nowEpochSec)) return@mapNotNull null
            MapMarker(
                node = node,
                latitude = position.latitude,
                longitude = position.longitude,
                opacity = opacity(node.lastHeardEpochSec, nowEpochSec, node.isLocal),
            )
        }

    fun glyphs(markers: List<MapMarker>, zoom: Double, cluster: Boolean = zoom < 14.0): List<MapGlyph> {
        if (!cluster || markers.size < 2) return markers.map { MapGlyph.Pin(it) }
        val cell = CLUSTER_RADIUS_PX
        val buckets = linkedMapOf<Pair<Int, Int>, MutableList<MapMarker>>()
        markers.forEach { marker ->
            val x = lonToWorldX(marker.longitude, zoom)
            val y = latToWorldY(marker.latitude, zoom)
            val key = (x / cell).toInt() to (y / cell).toInt()
            buckets.getOrPut(key) { mutableListOf() }.add(marker)
        }
        return buckets.values.map { group ->
            if (group.size == 1) {
                MapGlyph.Pin(group.first())
            } else {
                MapGlyph.Cluster(
                    latitude = group.map { it.latitude }.average(),
                    longitude = group.map { it.longitude }.average(),
                    count = group.size,
                    members = group,
                )
            }
        }
    }

    fun bounds(points: List<GeoPoint>): Pair<GeoPoint, GeoPoint>? {
        if (points.isEmpty()) return null
        val minLat = points.minOf { it.latitude }
        val maxLat = points.maxOf { it.latitude }
        val minLon = points.minOf { it.longitude }
        val maxLon = points.maxOf { it.longitude }
        return GeoPoint(minLat, minLon) to GeoPoint(maxLat, maxLon)
    }

    fun lonToWorldX(lon: Double, zoom: Double): Double {
        val scale = 256.0 * 2.0.pow(zoom)
        return (lon + 180.0) / 360.0 * scale
    }

    fun latToWorldY(lat: Double, zoom: Double): Double {
        val scale = 256.0 * 2.0.pow(zoom)
        val clamped = lat.coerceIn(-85.05112878, 85.05112878)
        val rad = Math.toRadians(clamped)
        val merc = ln(tan(PI / 4.0 + rad / 2.0))
        return (1.0 - merc / PI) / 2.0 * scale
    }

    fun networkColor(protocol: RadioProtocol): Long = when (protocol) {
        RadioProtocol.MESHCORE -> 0xFF3DDCFF
        RadioProtocol.MESHTASTIC -> 0xFFE0B13A
        RadioProtocol.RETICULUM -> 0xFFB388FF
    }

    fun clusterRadius(count: Int): Float = when {
        count >= 40 -> 22f
        count >= 15 -> 18f
        else -> 15f
    }

    fun fitZoom(points: List<GeoPoint>, widthPx: Double, heightPx: Double): Double {
        if (points.size < 2 || widthPx <= 0 || heightPx <= 0) return 12.0
        val lons = points.map { it.longitude }
        val lats = points.map { it.latitude }
        val lonSpan = max(0.01, lons.max() - lons.min())
        val latSpan = max(0.01, lats.max() - lats.min())
        val zoomLon = ln(widthPx * 360.0 / (lonSpan * 256.0)) / ln(2.0)
        val midLat = (lats.max() + lats.min()) / 2.0
        val zoomLat = ln(heightPx * 180.0 / (latSpan * 256.0 * cos(Math.toRadians(midLat)).coerceAtLeast(0.2))) / ln(2.0)
        return minOf(zoomLon, zoomLat).coerceIn(3.0, 16.0) - 0.4
    }
}
