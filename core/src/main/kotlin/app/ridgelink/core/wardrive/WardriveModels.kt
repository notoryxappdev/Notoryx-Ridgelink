package app.ridgelink.core.wardrive

import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioProtocol

data class WardrivePoint(
    val id: String,
    val sessionId: String,
    val timestampEpochMs: Long,
    val observer: GeoPoint,
    val nodeNum: Long,
    val nodeName: String,
    val protocol: RadioProtocol,
    val snr: Float?,
    val rssi: Int?,
    val hopsAway: Int?,
)

data class WardriveSession(
    val id: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long? = null,
    val pointCount: Int = 0,
)

object WardriveSampler {
    fun snapshot(
        sessionId: String,
        observer: GeoPoint,
        nodes: List<MeshNode>,
        nowMs: Long,
        idFactory: (MeshNode) -> String,
    ): List<WardrivePoint> = nodes.filter { !it.isLocal }.map { node ->
        WardrivePoint(
            id = idFactory(node),
            sessionId = sessionId,
            timestampEpochMs = nowMs,
            observer = observer,
            nodeNum = node.nodeNum,
            nodeName = node.displayName,
            protocol = node.protocol,
            snr = node.snr,
            rssi = node.rssi,
            hopsAway = node.hopsAway,
        )
    }

    fun coverageCsv(points: List<WardrivePoint>): String = buildString {
        appendLine("timestamp,lat,lon,node,name,protocol,snr,rssi,hops")
        points.forEach { point ->
            appendLine(
                listOf(
                    point.timestampEpochMs,
                    point.observer.latitude,
                    point.observer.longitude,
                    point.nodeNum,
                    point.nodeName.replace(',', ' '),
                    point.protocol.name,
                    point.snr ?: "",
                    point.rssi ?: "",
                    point.hopsAway ?: "",
                ).joinToString(","),
            )
        }
    }
}
