package app.ridgelink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.graphics.Paint
import app.ridgelink.core.map.DenseMeshSample
import app.ridgelink.core.map.MapFilter
import app.ridgelink.core.map.MapGlyph
import app.ridgelink.core.map.MapPresentation
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.ConnectionStatus
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioDevice
import app.ridgelink.core.model.RadioProtocol

@Composable
fun MapPreviewSurface(
    zoom: Double,
    showLabels: Boolean,
    selected: MeshNode? = null,
    dark: Boolean = true,
) {
    val now = 1_735_430_000L
    val nodes = DenseMeshSample.nodes(now)
    val markers = MapPresentation.markers(nodes, MapFilter(), now)
    val glyphs = MapPresentation.glyphs(markers, zoom)
    val land = if (dark) Color(0xFF0C0C0C) else Color(0xFFF4F1E8)
    val road = if (dark) Color(0xFF2A2A2A) else Color(0xFFD5DDD8)
    val water = if (dark) Color(0xFF1B1B1D) else Color(0xFFD5E4EA)
    Box(Modifier.fillMaxSize().background(land)) {
        Canvas(Modifier.fillMaxSize()) {
            val world = markers.map {
                MapPresentation.lonToWorldX(it.longitude, zoom) to MapPresentation.latToWorldY(it.latitude, zoom)
            }
            val minX = world.minOf { it.first }
            val maxX = world.maxOf { it.first }
            val minY = world.minOf { it.second }
            val maxY = world.maxOf { it.second }
            val pad = 56.0
            val scale = minOf(
                (size.width - pad * 2) / (maxX - minX).coerceAtLeast(1.0),
                (size.height - pad * 2) / (maxY - minY).coerceAtLeast(1.0),
            )
            fun project(lat: Double, lon: Double): Offset {
                val x = pad + (MapPresentation.lonToWorldX(lon, zoom) - minX) * scale
                val y = pad + (MapPresentation.latToWorldY(lat, zoom) - minY) * scale
                return Offset(x.toFloat(), y.toFloat())
            }
            drawRect(water, topLeft = Offset(size.width * 0.62f, 0f), size = androidx.compose.ui.geometry.Size(size.width * 0.38f, size.height))
            for (i in 0..8) {
                val y = size.height * (0.12f + i * 0.09f)
                drawLine(road, Offset(0f, y), Offset(size.width, y + 18f), strokeWidth = 3f)
            }
            for (i in 0..6) {
                val x = size.width * (0.08f + i * 0.14f)
                drawLine(road, Offset(x, 0f), Offset(x + 24f, size.height), strokeWidth = 2.4f)
            }
            val placedLabels = mutableListOf<androidx.compose.ui.geometry.Rect>()
            glyphs.forEach { glyph ->
                when (glyph) {
                    is MapGlyph.Cluster -> {
                        val center = project(glyph.latitude, glyph.longitude)
                        val radius = MapPresentation.clusterRadius(glyph.count) * 1.6f
                        drawCircle(Color(0xFF1F6F5B), radius, center)
                        drawCircle(Color(0xFFE7F6F0), radius, center, style = Stroke(2.5f))
                        drawContext.canvas.nativeCanvas.drawText(
                            glyph.count.toString(),
                            center.x,
                            center.y + 5f,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = android.graphics.Color.WHITE
                                textAlign = Paint.Align.CENTER
                                textSize = 22f
                                isFakeBoldText = true
                            },
                        )
                    }
                    is MapGlyph.Pin -> {
                        val center = project(glyph.marker.latitude, glyph.marker.longitude)
                        val color = Color(MapPresentation.networkColor(glyph.marker.node.protocol))
                            .copy(alpha = glyph.marker.opacity)
                        drawNodeGlyph(center, glyph.marker.node.kind, color, glyph.marker.node.isLocal)
                        if (showLabels && zoom >= MapPresentation.LABEL_ZOOM) {
                            val label = glyph.marker.node.displayName
                            val width = label.length * 6.2f
                            val rect = androidx.compose.ui.geometry.Rect(
                                center.x - width / 2f,
                                center.y + 10f,
                                center.x + width / 2f,
                                center.y + 26f,
                            )
                            val overlaps = placedLabels.any { it.overlaps(rect) }
                            if (!overlaps) {
                                placedLabels += rect
                                drawContext.canvas.nativeCanvas.drawText(
                                    label,
                                    center.x,
                                    center.y + 22f,
                                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                        this.color = android.graphics.Color.WHITE
                                        textAlign = Paint.Align.CENTER
                                        textSize = 16f
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        ConnectionStatusChip(
            ConnectionStatus(
                phase = ConnectionPhase.CONNECTED,
                device = RadioDevice("sample", "MeshCore", protocol = RadioProtocol.MESHCORE),
                message = "Connected",
                firmwareVersion = "v1.19.0-fhss3.3-test",
            ),
            Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PreviewControl(Icons.Outlined.MyLocation, "My location")
            PreviewControl(Icons.Outlined.ZoomOutMap, "Fit all nodes")
            PreviewControl(Icons.Outlined.FilterAlt, "Map filters")
        }
        Text(
            "OpenFreeMap © OpenMapTiles Data from OpenStreetMap",
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
        )
        selected?.let { node ->
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(node.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${if (node.protocol == RadioProtocol.MESHCORE) "MeshCore" else "Meshtastic®"} · ${node.kind.label}")
                Text("Last heard · SNR ${node.snr?.let { "%.1f".format(it) } ?: "—"} · RSSI ${node.rssi ?: "—"} · hops ${node.hopsAway ?: "—"} · batt ${node.batteryPercent ?: "—"}")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Message", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Text("Center", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PreviewControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    SmallFloatingActionButton(onClick = {}, shape = CircleShape) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNodeGlyph(
    center: Offset,
    kind: NodeKind,
    color: Color,
    local: Boolean,
) {
    val radius = if (local) 9f else 6.5f
    when (kind) {
        NodeKind.REPEATER -> {
            drawCircle(color, radius, center)
            drawCircle(Color.White, radius + 3.5f, center, style = Stroke(1.6f))
        }
        NodeKind.ROOM -> {
            drawRoundRect(
                color,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
            )
        }
        NodeKind.SENSOR -> {
            val path = Path().apply {
                moveTo(center.x, center.y - radius - 1f)
                lineTo(center.x + radius + 1f, center.y)
                lineTo(center.x, center.y + radius + 1f)
                lineTo(center.x - radius - 1f, center.y)
                close()
            }
            drawPath(path, color)
        }
        else -> drawCircle(color, radius, center)
    }
    if (local) drawCircle(Color.White, radius + 5f, center, style = Stroke(2f))
}
