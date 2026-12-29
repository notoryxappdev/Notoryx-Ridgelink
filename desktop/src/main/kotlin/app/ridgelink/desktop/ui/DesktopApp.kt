package app.ridgelink.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.ConversationKind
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
    val positioned = nodes.filter { it.position != null }
    val center = positioned.firstOrNull()?.position
    var zoom by remember { mutableIntStateOf(12) }
    val lat = center?.latitude ?: 39.0
    val lon = center?.longitude ?: -98.0
    var tiles by remember { mutableStateOf<Map<TileId, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(lat, lon, zoom) {
        val originX = OsmTiles.lonToTileX(lon, zoom) - 1.5
        val originY = OsmTiles.latToTileY(lat, zoom) - 1.5
        val loaded = mutableMapOf<TileId, ImageBitmap>()
        withContext(Dispatchers.IO) {
            for (dx in 0..6) {
                for (dy in 0..5) {
                    val tile = TileId(zoom, (originX.toInt() + dx).coerceAtLeast(0), (originY.toInt() + dy).coerceAtLeast(0))
                    OsmTiles.load(tile)?.let { loaded[tile] = it.toComposeImageBitmap() }
                }
            }
        }
        tiles = loaded
    }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Node map")
            OutlinedButton(onClick = { zoom = (zoom - 1).coerceAtLeast(3) }) { Text("−") }
            OutlinedButton(onClick = { zoom = (zoom + 1).coerceAtMost(17) }) { Text("+") }
            Text("© OpenStreetMap contributors", modifier = Modifier.clickable { openUrl(OsmTiles.COPYRIGHT_URL) })
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        Canvas(Modifier.fillMaxSize().background(Color(0xFFD9E4DC))) {
            val originX = OsmTiles.lonToTileX(lon, zoom) - 1.5
            val originY = OsmTiles.latToTileY(lat, zoom) - 1.5
            tiles.forEach { (tile, bitmap) ->
                val x = ((tile.x - originX) * 256).toFloat()
                val y = ((tile.y - originY) * 256).toFloat()
                drawImage(bitmap, topLeft = Offset(x, y))
            }
            positioned.forEach { node ->
                val point = node.position ?: return@forEach
                val (x, y) = OsmTiles.project(point.latitude, point.longitude, zoom, originX, originY)
                drawCircle(Color(0xFF1B4D3E), radius = 7f, center = Offset(x.toFloat(), y.toFloat()))
            }
        }
            Text(
                "© OpenStreetMap contributors",
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(Color(0xCCFFFFFF))
                    .clickable { openUrl(OsmTiles.COPYRIGHT_URL) }
                    .padding(6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            if (positioned.isEmpty()) {
                Text(
                    "No node positions yet. Sample mesh nodes appear after the handshake.",
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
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
