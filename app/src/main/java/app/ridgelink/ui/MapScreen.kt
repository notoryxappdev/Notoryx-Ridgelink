package app.ridgelink.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.location.LocationManager
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ridgelink.core.map.HeardWindow
import app.ridgelink.core.map.MapFilter
import app.ridgelink.core.map.MapPresentation
import app.ridgelink.core.map.MapStyleFonts
import app.ridgelink.core.map.NetworkFilter
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.wardrive.WardrivePoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NODE_SOURCE = "ridgelink-nodes"
private const val WARD_SOURCE = "ridgelink-wardrive"
private const val CLUSTER_LAYER = "ridgelink-clusters"
private const val CLUSTER_COUNT = "ridgelink-cluster-count"
private const val NODE_DOT = "ridgelink-node-dots"
private const val NODE_LAYER = "ridgelink-node-icons"
private const val LABEL_LAYER = "ridgelink-node-labels"
private const val WARD_LAYER = "ridgelink-wardrive-dots"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MapScreen(
    viewModel: MeshViewModel,
    onMessage: (String) -> Unit,
    onTraceroute: (Long) -> Unit,
) {
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val wardrivePoints by viewModel.wardrivePoints.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    var filter by remember { mutableStateOf(MapFilter()) }
    var selected by remember { mutableStateOf<MeshNode?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var usingFallback by remember { mutableStateOf(false) }
    var clicksBound by remember { mutableStateOf(false) }
    var cameraReady by remember { mutableStateOf(false) }
    val nodesRef = remember { mutableStateOf(nodes) }
    nodesRef.value = nodes
    val mapView = remember {
        MapView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            onCreate(null)
        }
    }
    val nowSec = System.currentTimeMillis() / 1000
    val markers = remember(nodes, filter, nowSec / 30) {
        MapPresentation.markers(nodes, filter, nowSec)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                mapView.also {
                    it.onStart()
                    it.onResume()
                }
            },
            update = { mapView ->
                mapView.getMapAsync { map ->
                    mapRef = map
                    map.uiSettings.isLogoEnabled = false
                    map.uiSettings.isAttributionEnabled = true
                    map.uiSettings.isCompassEnabled = false
                    val styleUrl = if (dark) DARK_STYLE else LIGHT_STYLE
                    if (map.style?.uri != styleUrl && !usingFallback) {
                        map.setStyle(styleUrl) { style ->
                            installNodeImages(style)
                            installLayers(style, dark)
                            if (!clicksBound) {
                                bindClicks(map, nodesRef) { node -> selected = node }
                                clicksBound = true
                            }
                            renderNodes(style, markers, wardrivePoints, filter.showWardrive)
                            if (!cameraReady && markers.isNotEmpty()) {
                                fitNodesWhenReady(mapView, map, markers.map { LatLng(it.latitude, it.longitude) })
                                cameraReady = true
                            }
                        }
                    } else {
                        map.getStyle { style ->
                            renderNodes(style, markers, wardrivePoints, filter.showWardrive)
                        }
                    }
                }
            },
        )

        DisposableEffect(mapView) {
            val fail = MapView.OnDidFailLoadingMapListener {
                if (!usingFallback) {
                    usingFallback = true
                    val json = context.assets.open("map/osm-raster.json").bufferedReader().use { it.readText() }
                    mapView.getMapAsync { map ->
                        map.setStyle(Style.Builder().fromJson(json)) { style ->
                            installNodeImages(style)
                            installLayers(style, dark)
                            renderNodes(style, markers, wardrivePoints, filter.showWardrive)
                            if (!cameraReady && markers.isNotEmpty()) {
                                fitNodesWhenReady(mapView, map, markers.map { LatLng(it.latitude, it.longitude) })
                                cameraReady = true
                            }
                        }
                    }
                }
            }
            mapView.addOnDidFailLoadingMapListener(fail)
            onDispose {
                mapView.removeOnDidFailLoadingMapListener(fail)
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
                mapRef = null
            }
        }

        LaunchedEffect(mapRef, markers.size, cameraReady) {
            val map = mapRef ?: return@LaunchedEffect
            if (!cameraReady && markers.isNotEmpty()) {
                fitNodesWhenReady(mapView, map, markers.map { LatLng(it.latitude, it.longitude) })
                cameraReady = true
            }
        }

        LaunchedEffect(dark) {
            val map = mapRef ?: return@LaunchedEffect
            usingFallback = false
            val styleUrl = if (dark) DARK_STYLE else LIGHT_STYLE
            clicksBound = false
            map.setStyle(styleUrl) { style ->
                installNodeImages(style)
                installLayers(style, dark)
                bindClicks(map, nodesRef) { node -> selected = node }
                clicksBound = true
                renderNodes(style, markers, wardrivePoints, filter.showWardrive)
            }
        }

        ConnectionStatusChip(
            status,
            Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )

        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapControl(Icons.Outlined.MyLocation, "My location") {
                val map = mapRef ?: return@MapControl
                val local = nodes.firstOrNull { it.isLocal }?.position
                val here = lastLocation(context) ?: local?.let { LatLng(it.latitude, it.longitude) }
                if (here != null) {
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(here, 13.5))
                }
            }
            MapControl(Icons.Outlined.ZoomOutMap, "Fit all nodes") {
                val map = mapRef ?: return@MapControl
                fitNodesWhenReady(mapView, map, markers.map { LatLng(it.latitude, it.longitude) })
            }
            MapControl(Icons.Outlined.FilterAlt, "Map filters") {
                showFilters = true
            }
        }

        Text(
            "${markers.size} shown",
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 28.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }

    if (showFilters) {
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Map layers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Network", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.network == NetworkFilter.ALL, { filter = filter.copy(network = NetworkFilter.ALL) }, { Text("All") })
                    FilterChip(filter.network == NetworkFilter.MESHCORE, { filter = filter.copy(network = NetworkFilter.MESHCORE) }, { Text("MeshCore") })
                    FilterChip(filter.network == NetworkFilter.MESHTASTIC, { filter = filter.copy(network = NetworkFilter.MESHTASTIC) }, { Text("Meshtastic®") })
                }
                Text("Node type", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.kinds.isEmpty(), { filter = filter.copy(kinds = emptySet()) }, { Text("All types") })
                    NodeKind.entries.filter { it != NodeKind.UNKNOWN }.forEach { kind ->
                        FilterChip(
                            selected = kind in filter.kinds,
                            onClick = {
                                val next = filter.kinds.toMutableSet()
                                if (!next.add(kind)) next.remove(kind)
                                filter = filter.copy(kinds = next)
                            },
                            label = { Text(kind.label) },
                        )
                    }
                }
                Text("Heard", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.heard == HeardWindow.HOUR, { filter = filter.copy(heard = HeardWindow.HOUR) }, { Text("Last 1h") })
                    FilterChip(filter.heard == HeardWindow.DAY, { filter = filter.copy(heard = HeardWindow.DAY) }, { Text("Last 24h") })
                    FilterChip(filter.heard == HeardWindow.ALL, { filter = filter.copy(heard = HeardWindow.ALL) }, { Text("All") })
                }
                FilterChip(
                    selected = filter.showWardrive,
                    onClick = { filter = filter.copy(showWardrive = !filter.showWardrive) },
                    label = { Text("Wardrive coverage") },
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    selected?.let { node ->
        ModalBottomSheet(onDismissRequest = { selected = null }) {
            NodeMapSheet(
                node = node,
                onMessage = {
                    selected = null
                    val key = if (node.protocol == RadioProtocol.MESHCORE) "mc_dm_${node.nodeNum}" else "dm_${node.nodeNum}"
                    onMessage(key)
                },
                onTraceroute = {
                    selected = null
                    viewModel.traceroute(node.nodeNum)
                    onTraceroute(node.nodeNum)
                },
                onCenter = {
                    node.position?.let { pos ->
                        mapRef?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pos.latitude, pos.longitude), 15.0))
                    }
                    selected = null
                },
            )
        }
    }

}

@Composable
private fun MapControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    SmallFloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
    ) {
        Icon(icon, contentDescription = label)
    }
}

@Composable
private fun NodeMapSheet(
    node: MeshNode,
    onMessage: () -> Unit,
    onTraceroute: () -> Unit,
    onCenter: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(node.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            listOf(
                if (node.protocol == RadioProtocol.MESHCORE) "MeshCore" else "Meshtastic®",
                node.kind.label,
                if (node.isLocal) "Your node" else null,
            ).filterNotNull().joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SheetRow("Last heard", node.lastHeardEpochSec?.let { formatHeard(it * 1000) } ?: "Unknown")
        SheetRow("SNR", node.snr?.let { "%.1f dB".format(it) } ?: "—")
        SheetRow("RSSI", node.rssi?.let { "$it dBm" } ?: "—")
        SheetRow("Hops", node.hopsAway?.toString() ?: "—")
        SheetRow("Battery", node.batteryPercent?.let { if (it > 100) "Powered" else "$it%" } ?: "—")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!node.isLocal) {
                Button(onClick = onMessage) { Text("Message") }
                if (node.protocol == RadioProtocol.MESHTASTIC) {
                    OutlinedButton(onClick = onTraceroute) { Text("Traceroute") }
                }
            }
            OutlinedButton(onClick = onCenter) { Text("Center") }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SheetRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

private fun formatHeard(epochMs: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochMs))

private fun installLayers(style: Style, dark: Boolean) {
    val textFont = MapStyleFonts.choose(style.json).toTypedArray()
    if (style.getSource(NODE_SOURCE) == null) {
        style.addSource(
            GeoJsonSource(
                NODE_SOURCE,
                FeatureCollection.fromFeatures(emptyArray()),
                GeoJsonOptions()
                    .withCluster(true)
                    .withClusterRadius(52)
                    .withClusterMaxZoom(13),
            ),
        )
    }
    if (style.getSource(WARD_SOURCE) == null) {
        style.addSource(GeoJsonSource(WARD_SOURCE, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getLayer(WARD_LAYER) == null) {
        style.addLayer(
            CircleLayer(WARD_LAYER, WARD_SOURCE).withProperties(
                PropertyFactory.circleRadius(3.5f),
                PropertyFactory.circleColor("#7CDBB0"),
                PropertyFactory.circleOpacity(0.45f),
            ),
        )
    }
    if (style.getLayer(CLUSTER_LAYER) == null) {
        style.addLayer(
            CircleLayer(CLUSTER_LAYER, NODE_SOURCE)
                .withFilter(Expression.has("point_count"))
                .withProperties(
                    PropertyFactory.circleColor("#1F6F5B"),
                    PropertyFactory.circleRadius(
                        Expression.step(
                            Expression.get("point_count"),
                            Expression.literal(16),
                            Expression.stop(12, 19),
                            Expression.stop(30, 23),
                        ),
                    ),
                    PropertyFactory.circleStrokeWidth(2f),
                    PropertyFactory.circleStrokeColor("#E7F6F0"),
                ),
        )
    }
    if (style.getLayer(NODE_DOT) == null) {
        style.addLayer(
            CircleLayer(NODE_DOT, NODE_SOURCE)
                .withFilter(Expression.not(Expression.has("point_count")))
                .withProperties(
                    PropertyFactory.circleColor(
                        Expression.match(
                            Expression.get("protocol"),
                            Expression.literal("#E0B13A"),
                            Expression.stop("MESHCORE", "#3DDCFF"),
                            Expression.stop("MESHTASTIC", "#E0B13A"),
                        ),
                    ),
                    PropertyFactory.circleRadius(
                        Expression.switchCase(
                            Expression.eq(Expression.get("local"), Expression.literal(1)),
                            Expression.literal(9),
                            Expression.literal(6.5),
                        ),
                    ),
                    PropertyFactory.circleStrokeWidth(2f),
                    PropertyFactory.circleStrokeColor("#F4FFF9"),
                    PropertyFactory.circleOpacity(Expression.get("opacity")),
                    PropertyFactory.circleStrokeOpacity(Expression.get("opacity")),
                ),
        )
    }
    if (textFont.isNotEmpty() && style.getLayer(CLUSTER_COUNT) == null) {
        style.addLayer(
            SymbolLayer(CLUSTER_COUNT, NODE_SOURCE)
                .withFilter(Expression.has("point_count"))
                .withProperties(
                    PropertyFactory.textField(Expression.toString(Expression.get("point_count"))),
                    PropertyFactory.textFont(textFont),
                    PropertyFactory.textSize(12f),
                    PropertyFactory.textColor("#F4FFF9"),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                ),
        )
    }
    if (style.getLayer(NODE_LAYER) == null) {
        val icons = SymbolLayer(NODE_LAYER, NODE_SOURCE)
            .withFilter(Expression.not(Expression.has("point_count")))
            .withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconSize(1f),
                PropertyFactory.iconOpacity(Expression.get("opacity")),
            )
        if (textFont.isNotEmpty()) {
            icons.withProperties(PropertyFactory.textFont(textFont))
        }
        style.addLayer(icons)
    }
    if (textFont.isNotEmpty() && style.getLayer(LABEL_LAYER) == null) {
        style.addLayer(
            SymbolLayer(LABEL_LAYER, NODE_SOURCE)
                .withFilter(Expression.not(Expression.has("point_count")))
                .withProperties(
                    PropertyFactory.textField(Expression.get("name")),
                    PropertyFactory.textFont(textFont),
                    PropertyFactory.textSize(11f),
                    PropertyFactory.textOffset(arrayOf(0f, 1.15f)),
                    PropertyFactory.textColor(if (dark) "#F3F7F5" else "#1A2420"),
                    PropertyFactory.textHaloColor(if (dark) "#101614" else "#F4F1E8"),
                    PropertyFactory.textHaloWidth(1.2f),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textAllowOverlap(false),
                )
                .also { it.minZoom = MapPresentation.LABEL_ZOOM.toFloat() },
        )
    }
}

private fun renderNodes(
    style: Style,
    markers: List<app.ridgelink.core.map.MapMarker>,
    wardrive: List<WardrivePoint>,
    showWardrive: Boolean,
) {
    val features = markers.map { marker ->
        val node = marker.node
        Feature.fromGeometry(Point.fromLngLat(marker.longitude, marker.latitude)).also { feature ->
            feature.addStringProperty("id", "${node.protocol}:${node.nodeNum}")
            feature.addStringProperty("name", node.displayName)
            feature.addStringProperty("icon", iconId(node))
            feature.addNumberProperty("opacity", marker.opacity.toDouble())
            feature.addNumberProperty("nodeNum", node.nodeNum.toDouble())
            feature.addNumberProperty("local", if (node.isLocal) 1 else 0)
            feature.addStringProperty("protocol", node.protocol.name)
        }
    }
    (style.getSource(NODE_SOURCE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(features))
    val wardFeatures = if (showWardrive) {
        wardrive.take(400).map { point ->
            Feature.fromGeometry(Point.fromLngLat(point.observer.longitude, point.observer.latitude))
        }
    } else {
        emptyList()
    }
    (style.getSource(WARD_SOURCE) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(wardFeatures))
    style.getLayer(WARD_LAYER)?.setProperties(
        PropertyFactory.visibility(if (showWardrive) "visible" else "none"),
    )
}

private fun bindClicks(
    map: MapLibreMap,
    nodes: androidx.compose.runtime.MutableState<List<MeshNode>>,
    onNode: (MeshNode) -> Unit,
) {
    map.addOnMapClickListener { latLng ->
        val screen = map.projection.toScreenLocation(latLng)
        val box = RectF(screen.x - 28f, screen.y - 28f, screen.x + 28f, screen.y + 28f)
        val cluster = map.queryRenderedFeatures(box, CLUSTER_LAYER).firstOrNull()
        if (cluster != null) {
            val next = (map.cameraPosition.zoom + 2.0).coerceAtMost(16.0)
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(latLng, next))
            return@addOnMapClickListener true
        }
        val hit = map.queryRenderedFeatures(box, NODE_LAYER, NODE_DOT).firstOrNull()
            ?: return@addOnMapClickListener false
        val nodeNum = hit.getNumberProperty("nodeNum")?.toLong() ?: return@addOnMapClickListener false
        val protocol = hit.getStringProperty("protocol")
        val node = nodes.value.firstOrNull { it.nodeNum == nodeNum && it.protocol.name == protocol }
            ?: return@addOnMapClickListener false
        onNode(node)
        true
    }
}

private fun installNodeImages(style: Style) {
    NodeKind.entries.forEach { kind ->
        listOf(RadioProtocol.MESHCORE, RadioProtocol.MESHTASTIC).forEach { protocol ->
            val id = iconId(kind, protocol, local = false)
            if (style.getImage(id) == null) style.addImage(id, markerBitmap(kind, protocol, local = false))
            val localId = iconId(kind, protocol, local = true)
            if (style.getImage(localId) == null) style.addImage(localId, markerBitmap(kind, protocol, local = true))
        }
    }
}

private fun iconId(node: MeshNode): String = iconId(node.kind, node.protocol, node.isLocal)

private fun iconId(kind: NodeKind, protocol: RadioProtocol, local: Boolean): String =
    "node-${kind.name.lowercase()}-${protocol.name.lowercase()}${if (local) "-local" else ""}"

private fun markerBitmap(kind: NodeKind, protocol: RadioProtocol, local: Boolean): Bitmap {
    val size = if (local) 42 else 32
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MapPresentation.networkColor(protocol).toInt()
        style = Paint.Style.FILL
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (local) 0xFFFFFFFF.toInt() else 0xE6FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = if (local) 4f else 2.4f
    }
    val cx = size / 2f
    val cy = size / 2f
    when (kind) {
        NodeKind.REPEATER -> {
            canvas.drawCircle(cx, cy, size * 0.28f, fill)
            canvas.drawCircle(cx, cy, size * 0.40f, stroke)
        }
        NodeKind.ROOM -> {
            val rect = RectF(cx - size * 0.28f, cy - size * 0.28f, cx + size * 0.28f, cy + size * 0.28f)
            canvas.drawRoundRect(rect, 5f, 5f, fill)
            canvas.drawRoundRect(rect, 5f, 5f, stroke)
        }
        NodeKind.SENSOR -> {
            val path = Path().apply {
                moveTo(cx, cy - size * 0.32f)
                lineTo(cx + size * 0.30f, cy)
                lineTo(cx, cy + size * 0.32f)
                lineTo(cx - size * 0.30f, cy)
                close()
            }
            canvas.drawPath(path, fill)
            canvas.drawPath(path, stroke)
        }
        else -> {
            canvas.drawCircle(cx, cy, size * 0.30f, fill)
            canvas.drawCircle(cx, cy, size * 0.30f, stroke)
        }
    }
    if (local) {
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawCircle(cx, cy, size * 0.46f, ring)
    }
    return bitmap
}

private fun fitNodesWhenReady(mapView: MapView, map: MapLibreMap, points: List<LatLng>, attempt: Int = 0) {
    if (points.isEmpty()) return
    if (mapView.width <= 0 || mapView.height <= 0) {
        if (attempt < 25) {
            mapView.postDelayed({ fitNodesWhenReady(mapView, map, points, attempt + 1) }, 40)
        }
        return
    }
    try {
        fitNodes(map, points)
    } catch (_: RuntimeException) {
        if (attempt < 25) {
            mapView.postDelayed({ fitNodesWhenReady(mapView, map, points, attempt + 1) }, 40)
        }
    }
}

private fun fitNodes(map: MapLibreMap, points: List<LatLng>) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 13.0))
        return
    }
    val bounds = LatLngBounds.Builder().includes(points).build()
    map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 80))
}

private fun lastLocation(context: android.content.Context): LatLng? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val location = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        ?: return null
    return LatLng(location.latitude, location.longitude)
}
