package app.ridgelink.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import app.ridgelink.core.map.HeardWindow
import app.ridgelink.core.map.MapFilter
import app.ridgelink.core.map.MapGlyph
import app.ridgelink.core.map.MapPresentation
import app.ridgelink.core.map.NetworkFilter
import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.ConversationKind
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.desktop.DesktopController
import app.ridgelink.desktop.OsmTiles
import app.ridgelink.desktop.TileId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Pane { CHATS, NODES, MAP, RADIO, BRIDGE, FIRMWARE, ABOUT, LICENSES }

@Composable
fun DesktopApp(controller: DesktopController) {
    RidgelinkTheme {
        var pane by remember { mutableStateOf(Pane.CHATS) }
        val status by controller.status.collectAsState()
        val log by controller.log.collectAsState()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                ConnectionBar(controller)
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.width(168.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        NavButton("Chats", pane == Pane.CHATS) { pane = Pane.CHATS }
                        NavButton("Nodes", pane == Pane.NODES) { pane = Pane.NODES }
                        NavButton("Map", pane == Pane.MAP) { pane = Pane.MAP }
                        NavButton("Radio", pane == Pane.RADIO) { pane = Pane.RADIO }
                        NavButton("Bridge", pane == Pane.BRIDGE) { pane = Pane.BRIDGE }
                        NavButton("Firmware", pane == Pane.FIRMWARE) { pane = Pane.FIRMWARE }
                        NavButton("About", pane == Pane.ABOUT || pane == Pane.LICENSES) { pane = Pane.ABOUT }
                        Spacer(Modifier.height(12.dp))
                        Text(status.message, style = MaterialTheme.typography.bodySmall)
                        status.firmwareVersion?.let {
                            Text("fw $it", style = MaterialTheme.typography.bodySmall)
                        }
                        if (log != status.message) {
                            Text(log, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Box(Modifier.fillMaxSize().padding(12.dp)) {
                        when (pane) {
                            Pane.CHATS -> ChatsPane(controller)
                            Pane.NODES -> NodesPane(controller)
                            Pane.MAP -> MapPane(controller)
                            Pane.RADIO -> RadioPane(controller)
                            Pane.BRIDGE -> BridgePane(controller)
                            Pane.FIRMWARE -> FirmwarePane(controller)
                            Pane.ABOUT -> AboutPane(controller) { pane = Pane.LICENSES }
                            Pane.LICENSES -> LicensesPane()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label) }
    }
}

@Composable
private fun ConnectionBar(controller: DesktopController) {
    val usb by controller.usbDevices.collectAsState()
    val ble by controller.bleDevices.collectAsState()
    val bleMessage by controller.bleMessage.collectAsState()
    var host by remember { mutableStateOf("192.168.1.10") }
    var meshCoreUsb by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { controller.refreshUsb() }) { Text("USB ports") }
            usb.take(3).forEach { device ->
                OutlinedButton(onClick = {
                    controller.connectUsb(device.address, if (meshCoreUsb) RadioProtocol.MESHCORE else device.protocol)
                }) { Text(device.address) }
            }
            FilterChip(selected = meshCoreUsb, onClick = { meshCoreUsb = !meshCoreUsb }, label = { Text("USB as MeshCore") })
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("TCP host") },
                modifier = Modifier.width(160.dp),
                singleLine = true,
            )
            Button(onClick = { controller.connectTcp(host.trim()) }) { Text("TCP") }
            OutlinedButton(onClick = { controller.scanBle() }) { Text("Scan BLE") }
            ble.take(2).forEach { device ->
                OutlinedButton(onClick = { controller.connectBle(device) }) { Text(device.name) }
            }
            OutlinedButton(onClick = { controller.connectSampleMeshtastic() }) { Text("Sample mesh") }
            OutlinedButton(onClick = { controller.connectSampleMeshCore() }) { Text("Sample MeshCore") }
            OutlinedButton(onClick = { controller.disconnectAll() }) { Text("Disconnect") }
        }
        Text(bleMessage, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ChatsPane(controller: DesktopController) {
    val messages by controller.messages.collectAsState()
    val channels by controller.channels.collectAsState()
    val nodes by controller.nodes.collectAsState()
    var selected by remember { mutableStateOf(ConversationId.channel(0)) }
    var draft by remember { mutableStateOf("") }
    val conversations = remember(channels, nodes) {
        val fromChannels = channels.filter { it.role != ChannelRole.DISABLED }.map { channel ->
            if (channel.protocol == RadioProtocol.MESHCORE) {
                ConversationId.meshCoreChannel(channel.index) to "MeshCore ${channel.displayName}"
            } else {
                ConversationId.channel(channel.index) to channel.displayName
            }
        }
        val directs = nodes.filter { !it.isLocal && it.nodeNum != 0L && it.nodeNum != 0xFFFF_FFFFL }.map { node ->
            val id = if (node.protocol == RadioProtocol.MESHCORE) {
                ConversationId.meshCoreDirect(node.nodeNum)
            } else {
                ConversationId.direct(node.nodeNum)
            }
            id to node.displayName
        }
        (fromChannels + directs).ifEmpty { listOf(ConversationId.channel(0) to "Primary") }
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(Modifier.width(220.dp).fillMaxHeight()) {
            items(conversations) { (id, label) ->
                Text(
                    label,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { selected = id }
                        .padding(8.dp)
                        .background(if (selected == id) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent),
                )
            }
        }
        Column(Modifier.fillMaxSize()) {
            val thread = messages.filter { it.conversation == selected }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(thread) { message ->
                    val who = if (message.outgoing) {
                        "You"
                    } else {
                        nodes.firstOrNull { it.nodeNum == message.fromNode }?.displayName ?: "Node"
                    }
                    Text("$who: ${message.text}", modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Message") },
                    singleLine = true,
                )
                Button(onClick = {
                    val text = draft.trim()
                    if (text.isEmpty()) return@Button
                    val protocol = if (selected.key.startsWith("mc:")) RadioProtocol.MESHCORE else RadioProtocol.MESHTASTIC
                    if (selected.kind == ConversationKind.CHANNEL) {
                        val index = selected.key.substringAfterLast(':').toIntOrNull() ?: 0
                        controller.sendChannel(index, text, protocol)
                    } else {
                        val node = selected.key.substringAfterLast(':').toLongOrNull() ?: 0L
                        controller.sendDirect(node, text, protocol)
                    }
                    draft = ""
                }) { Text("Send") }
            }
        }
    }
}

@Composable
private fun NodesPane(controller: DesktopController) {
    val nodes by controller.nodes.collectAsState()
    val visible = nodes.filter { it.nodeNum != 0L && it.nodeNum != 0xFFFF_FFFFL }
    if (visible.isEmpty()) {
        Text("Connect a radio to load nodes.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(visible) { node ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(node.displayName + if (node.isLocal) " (local)" else "", style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(
                        node.protocol.name,
                        node.userId,
                        node.snr?.let { "SNR $it" },
                        node.batteryPercent?.let { "batt $it%" },
                        node.hopsAway?.let { "hops $it" },
                        node.position?.let { "${it.latitude}, ${it.longitude}" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MapPane(controller: DesktopController) {
    val nodes by controller.nodes.collectAsState()
    val dark = isSystemInDarkTheme()
    var filter by remember { mutableStateOf(MapFilter(showWardrive = false)) }
    var zoom by remember { mutableIntStateOf(11) }
    var selected by remember { mutableStateOf<MeshNode?>(null) }
    val now = System.currentTimeMillis() / 1000
    val markers = MapPresentation.markers(nodes, filter, now)
    val glyphs = MapPresentation.glyphs(markers, zoom.toDouble())
    val center = markers.firstOrNull { it.node.isLocal } ?: markers.firstOrNull()
    var lat by remember { mutableStateOf(center?.latitude ?: 39.0) }
    var lon by remember { mutableStateOf(center?.longitude ?: -98.0) }
    var tiles by remember { mutableStateOf<Map<TileId, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(lat, lon, zoom) {
        val originX = OsmTiles.lonToTileX(lon, zoom) - 2.0
        val originY = OsmTiles.latToTileY(lat, zoom) - 2.0
        val loaded = mutableMapOf<TileId, ImageBitmap>()
        withContext(Dispatchers.IO) {
            for (dx in 0..8) {
                for (dy in 0..6) {
                    val tile = TileId(zoom, (originX.toInt() + dx).coerceAtLeast(0), (originY.toInt() + dy).coerceAtLeast(0))
                    OsmTiles.load(tile)?.let { loaded[tile] = it.toComposeImageBitmap() }
                }
            }
        }
        tiles = loaded
    }
    val tileFilter = if (dark) {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.35f, 0.05f, 0.05f, 0f, 8f,
                    0.05f, 0.40f, 0.08f, 0f, 10f,
                    0.04f, 0.06f, 0.38f, 0f, 12f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
    } else {
        null
    }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Node map")
            OutlinedButton(onClick = { zoom = (zoom - 1).coerceAtLeast(3) }) { Text("−") }
            OutlinedButton(onClick = { zoom = (zoom + 1).coerceAtMost(17) }) { Text("+") }
            OutlinedButton(onClick = {
                val local = nodes.firstOrNull { it.isLocal }?.position
                if (local != null) {
                    lat = local.latitude
                    lon = local.longitude
                    zoom = 13
                }
            }) { Text("My node") }
            OutlinedButton(onClick = {
                val points = markers.mapNotNull { it.node.position }
                if (points.isNotEmpty()) {
                    lat = points.map { it.latitude }.average()
                    lon = points.map { it.longitude }.average()
                    zoom = MapPresentation.fitZoom(points, 900.0, 640.0).toInt().coerceIn(3, 16)
                }
            }) { Text("Fit all") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            FilterChip(filter.network == NetworkFilter.ALL, { filter = filter.copy(network = NetworkFilter.ALL) }, { Text("All nets") })
            FilterChip(filter.network == NetworkFilter.MESHCORE, { filter = filter.copy(network = NetworkFilter.MESHCORE) }, { Text("MeshCore") })
            FilterChip(filter.network == NetworkFilter.MESHTASTIC, { filter = filter.copy(network = NetworkFilter.MESHTASTIC) }, { Text("Meshtastic®") })
            FilterChip(filter.heard == HeardWindow.HOUR, { filter = filter.copy(heard = HeardWindow.HOUR) }, { Text("1h") })
            FilterChip(filter.heard == HeardWindow.DAY, { filter = filter.copy(heard = HeardWindow.DAY) }, { Text("24h") })
            FilterChip(filter.heard == HeardWindow.ALL, { filter = filter.copy(heard = HeardWindow.ALL) }, { Text("All heard") })
            FilterChip(filter.kinds == setOf(NodeKind.REPEATER), {
                filter = filter.copy(kinds = if (filter.kinds == setOf(NodeKind.REPEATER)) emptySet() else setOf(NodeKind.REPEATER))
            }, { Text("Repeaters") })
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            Canvas(
                Modifier.fillMaxSize().background(if (dark) Color(0xFF101614) else Color(0xFFD9E4DC)).pointerInput(glyphs, zoom, lat, lon) {
                    detectTapGestures { tap ->
                        val originX = OsmTiles.lonToTileX(lon, zoom) - 2.0
                        val originY = OsmTiles.latToTileY(lat, zoom) - 2.0
                        val hit = glyphs.minByOrNull { glyph ->
                            val point = when (glyph) {
                                is MapGlyph.Pin -> OsmTiles.project(glyph.marker.latitude, glyph.marker.longitude, zoom, originX, originY)
                                is MapGlyph.Cluster -> OsmTiles.project(glyph.latitude, glyph.longitude, zoom, originX, originY)
                            }
                            val dx = point.first - tap.x
                            val dy = point.second - tap.y
                            dx * dx + dy * dy
                        }
                        when (hit) {
                            is MapGlyph.Cluster -> {
                                lat = hit.latitude
                                lon = hit.longitude
                                zoom = (zoom + 2).coerceAtMost(17)
                            }
                            is MapGlyph.Pin -> selected = hit.marker.node
                            null -> Unit
                        }
                    }
                },
            ) {
                val originX = OsmTiles.lonToTileX(lon, zoom) - 2.0
                val originY = OsmTiles.latToTileY(lat, zoom) - 2.0
                tiles.forEach { (tile, bitmap) ->
                    val x = ((tile.x - originX) * 256).toFloat()
                    val y = ((tile.y - originY) * 256).toFloat()
                    drawImage(bitmap, topLeft = Offset(x, y), colorFilter = tileFilter)
                }
                glyphs.forEach { glyph ->
                    when (glyph) {
                        is MapGlyph.Cluster -> {
                            val (x, y) = OsmTiles.project(glyph.latitude, glyph.longitude, zoom, originX, originY)
                            val radius = MapPresentation.clusterRadius(glyph.count)
                            drawCircle(Color(0xFF1F6F5B), radius, Offset(x.toFloat(), y.toFloat()))
                            drawCircle(Color(0xFFE7F6F0), radius, Offset(x.toFloat(), y.toFloat()), style = Stroke(2f))
                        }
                        is MapGlyph.Pin -> {
                            val (x, y) = OsmTiles.project(glyph.marker.latitude, glyph.marker.longitude, zoom, originX, originY)
                            val color = Color(MapPresentation.networkColor(glyph.marker.node.protocol)).copy(alpha = glyph.marker.opacity)
                            drawDesktopNode(Offset(x.toFloat(), y.toFloat()), glyph.marker.node, color)
                        }
                    }
                }
            }
            Text(
                OsmTiles.ATTRIBUTION,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(if (dark) Color(0xCC101614) else Color(0xCCFFFFFF))
                    .clickable { openUrl(OsmTiles.COPYRIGHT_URL) }
                    .padding(6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            selected?.let { node ->
                Column(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(12.dp)
                        .width(260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(node.displayName, style = MaterialTheme.typography.titleMedium)
                    Text("${if (node.protocol == RadioProtocol.MESHCORE) "MeshCore" else "Meshtastic®"} · ${node.kind.label}")
                    Text("SNR ${node.snr ?: "—"} · RSSI ${node.rssi ?: "—"} · hops ${node.hopsAway ?: "—"}")
                    Text("Battery ${node.batteryPercent ?: "—"}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            node.position?.let {
                                lat = it.latitude
                                lon = it.longitude
                                zoom = 14
                            }
                        }) { Text("Center") }
                        OutlinedButton(onClick = { selected = null }) { Text("Close") }
                    }
                }
            }
            if (markers.isEmpty()) {
                Text(
                    "No node positions yet. Sample mesh nodes appear after the handshake.",
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDesktopNode(
    center: Offset,
    node: MeshNode,
    color: Color,
) {
    val radius = if (node.isLocal) 8f else 6f
    when (node.kind) {
        NodeKind.ROOM -> drawRect(color, topLeft = Offset(center.x - radius, center.y - radius), size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2))
        NodeKind.SENSOR -> {
            val path = Path().apply {
                moveTo(center.x, center.y - radius - 1f)
                lineTo(center.x + radius, center.y)
                lineTo(center.x, center.y + radius + 1f)
                lineTo(center.x - radius, center.y)
                close()
            }
            drawPath(path, color)
        }
        NodeKind.REPEATER -> {
            drawCircle(color, radius, center)
            drawCircle(Color.White, radius + 3f, center, style = Stroke(1.5f))
        }
        else -> drawCircle(color, radius, center)
    }
    if (node.isLocal) drawCircle(Color.White, radius + 4.5f, center, style = Stroke(2f))
}

@Composable
private fun RadioPane(controller: DesktopController) {
    val config by controller.config.collectAsState()
    val mesh by controller.meshtasticStatus.collectAsState()
    var longName by remember(config.ownerLongName) { mutableStateOf(config.ownerLongName) }
    var shortName by remember(config.ownerShortName) { mutableStateOf(config.ownerShortName) }
    var region by remember(config.regionCode) { mutableStateOf(config.regionCode) }
    var preset by remember(config.modemPreset) { mutableStateOf(config.modemPreset) }
    var hop by remember(config.hopLimit) { mutableStateOf(config.hopLimit.toString()) }
    var role by remember(config.deviceRole) { mutableStateOf(config.deviceRole) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Radio settings", style = MaterialTheme.typography.headlineSmall)
        Text(mesh.message)
        Text("Firmware ${mesh.firmwareVersion ?: "unknown"} · hardware ${mesh.hardwareModel ?: "unknown"}")
        OutlinedTextField(longName, { longName = it }, label = { Text("Long name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(shortName, { shortName = it }, label = { Text("Short name") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { controller.saveOwner(longName, shortName) }) { Text("Save owner") }
        OutlinedTextField(region, { region = it }, label = { Text("Region") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(preset, { preset = it }, label = { Text("Modem preset") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(hop, { hop = it }, label = { Text("Hop limit") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { controller.saveRadio(region, preset, hop.toIntOrNull() ?: 3) }) { Text("Save LoRa") }
        OutlinedTextField(role, { role = it }, label = { Text("Device role") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { controller.saveDeviceRole(role) }) { Text("Save role") }
        Text("Channels", style = MaterialTheme.typography.titleMedium)
        config.channels.forEach { channel ->
            Text("${channel.index}: ${channel.displayName} (${channel.role})")
        }
    }
}

@Composable
private fun BridgePane(controller: DesktopController) {
    val mesh by controller.meshtasticStatus.collectAsState()
    val core by controller.meshCoreStatus.collectAsState()
    val bridge by controller.bridgeStatus.collectAsState()
    val channels by controller.channels.collectAsState()
    val meshChannels = channels.filter { it.protocol == RadioProtocol.MESHTASTIC && it.role != ChannelRole.DISABLED }
    val coreChannels = channels.filter { it.protocol == RadioProtocol.MESHCORE && it.role != ChannelRole.DISABLED }
    var meshIndex by remember { mutableIntStateOf(meshChannels.firstOrNull()?.index ?: 0) }
    var coreIndex by remember { mutableIntStateOf(coreChannels.firstOrNull()?.index ?: 0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Channel bridge", style = MaterialTheme.typography.headlineSmall)
        Text("Meshtastic®: ${mesh.message}")
        Text("MeshCore: ${core.message}")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bridge enabled")
            Switch(checked = bridge.armed, onCheckedChange = { controller.setBridgeEnabled(it) })
        }
        Text(bridge.lastEvent)
        Text("Relayed ${bridge.relayed} · duplicates ${bridge.droppedDuplicates} · loops ${bridge.droppedLoops}")
        OutlinedTextField(meshIndex.toString(), { meshIndex = it.toIntOrNull() ?: 0 }, label = { Text("Meshtastic channel") })
        OutlinedTextField(coreIndex.toString(), { coreIndex = it.toIntOrNull() ?: 0 }, label = { Text("MeshCore channel") })
        Button(onClick = { controller.addBridgePair(meshIndex, coreIndex) }) { Text("Add pair") }
        bridge.pairs.forEach { pair ->
            Text("Meshtastic ch${pair.meshtasticChannel} ↔ MeshCore ch${pair.meshCoreChannel}")
        }
        Text("Connect both radios, add a channel pair, then enable the bridge. Relayed text is prefixed with the sender name.")
    }
}

@Composable
private fun FirmwarePane(controller: DesktopController) {
    val state by controller.firmwareState.collectAsState()
    var confirmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { controller.refreshFirmwareBoard() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Firmware", style = MaterialTheme.typography.headlineSmall)
        Text(state.warning)
        Text(state.message)
        state.board?.let { Text("Board ${it.boardId} · ${it.platform} · ${state.method}") }
        state.release?.let { Text("Release ${it.tag}") }
        state.fileName?.let { Text("Image $it") }
        state.sha256Hex?.let { Text("SHA-256 $it") }
        if (state.progress > 0f) Text("Progress ${(state.progress * 100).toInt()}%")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { controller.refreshFirmwareBoard(); controller.checkFirmwareRelease() }) { Text("Check official release") }
            Button(onClick = { controller.downloadFirmware() }, enabled = state.board != null && !state.busy) { Text("Download") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
            Text("I understand flashing can brick the radio")
        }
        Button(onClick = { controller.installFirmware(confirmed) }, enabled = confirmed && !state.busy) { Text("Install firmware") }
        state.uf2Steps.forEach { Text(it) }
    }
}
