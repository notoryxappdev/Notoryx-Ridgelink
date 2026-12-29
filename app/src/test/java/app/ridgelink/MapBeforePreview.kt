package app.ridgelink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import app.ridgelink.core.map.DenseMeshSample
import app.ridgelink.core.map.MapPresentation
import app.ridgelink.ui.RidgelinkTheme

/** Previous map treatment, drawn with the same dense sample used for the redesign. */
@Composable
fun MapBeforePreview() {
    RidgelinkTheme {
        val nodes = DenseMeshSample.nodes().filter { it.position != null }
        Column(Modifier.fillMaxSize().background(Color(0xFFF4F1E8))) {
            Text(
                "Connected · MeshCore · fw v1.19.0-fhss3.3-test",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                color = Color(0xFF1B4D3E),
                maxLines = 1,
            )
            Text(
                "${nodes.size} nodes · 0 wardrive points · 0 APRS",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Canvas(Modifier.fillMaxSize().background(Color(0xFFE6E0D4))) {
                    val zoom = 11.4
                    val left = MapPresentation.lonToWorldX(DenseMeshSample.CENTER_LON - 0.07, zoom)
                    val top = MapPresentation.latToWorldY(DenseMeshSample.CENTER_LAT + 0.05, zoom)
                    drawRect(Color(0xFFB7D3A8))
                    nodes.forEach { node ->
                        val pos = node.position ?: return@forEach
                        val x = (MapPresentation.lonToWorldX(pos.longitude, zoom) - left).toFloat()
                        val y = (MapPresentation.latToWorldY(pos.latitude, zoom) - top).toFloat()
                        val pin = Path().apply {
                            moveTo(x, y)
                            lineTo(x - 8f, y - 18f)
                            lineTo(x + 8f, y - 18f)
                            close()
                        }
                        drawPath(pin, Color(0xFF2E7D32))
                        drawCircle(Color(0xFF1B5E20), 7f, Offset(x, y - 22f))
                    }
                }
                Text(
                    "© OpenStreetMap contributors",
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color(0xCCFFFFFF)).padding(4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    "© OpenStreetMap contributors",
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0xCCFFFFFF)).padding(4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
