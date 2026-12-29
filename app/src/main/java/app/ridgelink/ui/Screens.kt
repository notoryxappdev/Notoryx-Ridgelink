package app.ridgelink.ui

import android.view.ViewGroup
import androidx.compose.foundation.clickable
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.ConversationKind
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.nodeIdHex
import org.meshtastic.proto.ConfigProtos
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConnectionBanner(viewModel: MeshViewModel) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val color = when (status.phase) {
        ConnectionPhase.CONNECTED -> MaterialTheme.colorScheme.primary
        ConnectionPhase.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    Text(
        text = buildString {
            append(status.message)
            status.device?.let { append(" · ${it.name}") }
            status.firmwareVersion?.let { append(" · fw $it") }
        },
        color = color,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(viewModel: MeshViewModel, onOpen: (String) -> Unit, onNeedRadio: () -> Unit) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val unread by viewModel.unreadCounts.collectAsStateWithLifecycle()
    val directs = messages.filter { it.conversation.kind == ConversationKind.DIRECT }
        .map { it.conversation.key }
        .distinct()

    Column(Modifier.fillMaxSize()) {
        ConnectionBanner(viewModel)
        val reticulumChats = messages.filter { it.conversation.key.startsWith("rn:dm:") }.map { it.conversation.key }.distinct()
        if (status.phase != ConnectionPhase.CONNECTED && channels.isEmpty() && reticulumChats.isEmpty()) {
            EmptyHint("Connect a radio to load channels and messages.", onNeedRadio)
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item { SectionLabel("Channels") }
            items(channels.filter { it.role != ChannelRole.DISABLED }, key = { "${it.protocol}:${it.index}" }) { channel ->
                val key = if (channel.protocol == app.ridgelink.core.model.RadioProtocol.MESHCORE) "mc:ch:${channel.index}" else "ch:${channel.index}"
                val last = messages.lastOrNull { it.conversation.key == key }
                val count = unread[key] ?: 0
                val family = if (channel.protocol == app.ridgelink.core.model.RadioProtocol.MESHCORE) "MeshCore" else "Meshtastic®"
                ChatRow(
                    title = "$family · ${channel.displayName}" + if (count > 0) " · $count unread" else "",
                    subtitle = last?.text ?: "No messages yet",
                    meta = last?.let { formatTime(it.timestampEpochMs) } ?: channel.role.name.lowercase(),
                    onClick = { onOpen(key.replace(':', '_')) },
                )
            }
            if (reticulumChats.isNotEmpty()) {
                item { SectionLabel("Reticulum / LXMF") }
                items(reticulumChats) { key ->
                    val last = messages.lastOrNull { it.conversation.key == key }
                    ChatRow(
                        title = "LXMF · ${key.substringAfterLast(':').take(12)}",
                        subtitle = last?.text ?: "",
                        meta = last?.let { formatTime(it.timestampEpochMs) }.orEmpty(),
                        onClick = { onOpen(key.replace(':', '_')) },
                    )
                }
            }
            item { SectionLabel("Direct messages") }
            if (directs.isEmpty()) {
                item {
                    Text(
                        "Open a node to start a direct message.",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(directs) { key ->
                val nodeNum = key.substringAfterLast(':').toLongOrNull() ?: 0L
                val node = nodes.firstOrNull { it.nodeNum == nodeNum }
                val last = messages.lastOrNull { it.conversation.key == key }
                val count = unread[key] ?: 0
                ChatRow(
                    title = (node?.displayName ?: nodeIdHex(nodeNum)) + if (count > 0) " · $count unread" else "",
                    subtitle = last?.text ?: "",
                    meta = last?.let { formatTime(it.timestampEpochMs) }.orEmpty(),
                    onClick = { onOpen(key.replace(':', '_')) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(viewModel: MeshViewModel, conversationKey: String, onBack: () -> Unit) {
    val key = conversationKey.replace('_', ':')
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val thread = messages.filter { it.conversation.key == key }
    var draft by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(key) { viewModel.markRead(key) }
    val title = when {
        key.startsWith("ch:") || key.startsWith("mc:ch:") -> {
            val index = key.substringAfterLast(':').toIntOrNull() ?: 0
            channels.firstOrNull { it.index == index }?.displayName ?: "Channel $index"
        }
        key.startsWith("dm:") || key.startsWith("mc:dm:") -> {
            val num = key.substringAfterLast(':').toLongOrNull() ?: 0L
            nodes.firstOrNull { it.nodeNum == num }?.displayName ?: nodeIdHex(num)
        }
        key.startsWith("rn:dm:") -> "LXMF · ${key.substringAfterLast(':').take(12)}"
        else -> "Chat"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                reverseLayout = false,
            ) {
                items(thread, key = { it.id }) { message ->
                    MessageBubble(message, nodes)
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Message") },
                    maxLines = 4,
                )
                IconButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isEmpty()) return@IconButton
                        if (key.startsWith("mc:ch:")) {
                            viewModel.sendChannel(key.substringAfterLast(':').toInt(), text, app.ridgelink.core.model.RadioProtocol.MESHCORE)
                        } else if (key.startsWith("ch:")) {
                            viewModel.sendChannel(key.substringAfterLast(':').toInt(), text, app.ridgelink.core.model.RadioProtocol.MESHTASTIC)
                        } else if (key.startsWith("mc:dm:")) {
                            viewModel.sendDirect(key.substringAfterLast(':').toLong(), text, meshCore = true)
                        } else if (key.startsWith("dm:")) {
                            viewModel.sendDirect(key.substringAfterLast(':').toLong(), text)
                        } else if (key.startsWith("rn:dm:")) {
                            viewModel.sendLxmf(key.substringAfterLast(':'), text)
                        }
                        draft = ""
                    },
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(viewModel: MeshViewModel, onOpen: (Long) -> Unit, onNeedRadio: () -> Unit) {
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ConnectionBanner(viewModel)
        if (nodes.isEmpty()) {
            EmptyHint(
                if (status.phase == ConnectionPhase.CONNECTED) "Waiting for the node database…"
                else "Connect a radio to load nodes.",
                onNeedRadio,
            )
            return
        }
        LazyColumn {
            items(nodes, key = { "${it.protocol}:${it.nodeNum}" }) { node ->
                NodeRow(node) { onOpen(node.nodeNum) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeDetailScreen(
    viewModel: MeshViewModel,
    nodeNum: Long,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onTraceroute: () -> Unit,
) {
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val node = nodes.firstOrNull { it.nodeNum == nodeNum }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(node?.displayName ?: nodeIdHex(nodeNum)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (node == null) {
                Text("Node is no longer in the database.")
                return@Column
            }
            Detail("Node ID", node.userId)
            Detail("Short name", node.shortName.ifBlank { "—" })
            Detail("Last heard", node.lastHeardEpochSec?.let { formatTime(it * 1000) } ?: "Unknown")
            Detail("SNR", node.snr?.let { "%.1f dB".format(it) } ?: "—")
            Detail("RSSI", node.rssi?.let { "$it dBm" } ?: "—")
            Detail("Battery", node.batteryPercent?.let { if (it > 100) "Powered" else "$it%" } ?: "—")
            Detail("Hops away", node.hopsAway?.toString() ?: "—")
            Detail(
                "Position",
                node.position?.let { "%.5f, %.5f".format(it.latitude, it.longitude) } ?: "No position",
            )
            Detail("Hardware", node.hardwareModel ?: "—")
            Spacer(Modifier.height(16.dp))
            Detail("Protocol", node.protocol.name)
            if (!node.isLocal) {
                val dmKey = if (node.protocol == app.ridgelink.core.model.RadioProtocol.MESHCORE) {
                    "mc_dm_${node.nodeNum}"
                } else {
                    "dm_${node.nodeNum}"
                }
                Button(onClick = { onMessage(dmKey) }) { Text("Direct message") }
                if (node.protocol == app.ridgelink.core.model.RadioProtocol.MESHTASTIC) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onTraceroute) { Text("Traceroute") }
                }
            }
        }
    }
}

@Composable
fun MapScreen(viewModel: MeshViewModel) {
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val wardrivePoints by viewModel.wardrivePoints.collectAsStateWithLifecycle()
    val aprsPositions by viewModel.aprsPositions.collectAsStateWithLifecycle()
    val positioned = nodes.filter { it.position != null }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        ConnectionBanner(viewModel)
        Text(
            "${positioned.size} nodes · ${wardrivePoints.size} wardrive points · ${aprsPositions.size} APRS",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                MapView(context).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    controller.setZoom(12.0)
                    overlays.add(CopyrightOverlay(context))
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { map ->
                map.overlays.removeAll { it is Marker }
                wardrivePoints.take(200).forEach { point ->
                    val marker = Marker(map)
                    marker.position = GeoPoint(point.observer.latitude, point.observer.longitude)
                    marker.title = "Wardrive · ${point.nodeName}"
                    marker.snippet = point.snr?.let { "SNR %.1f".format(it) }
                    map.overlays.add(marker)
                }
                aprsPositions.forEach { position ->
                    val marker = Marker(map)
                    marker.position = GeoPoint(position.point.latitude, position.point.longitude)
                    marker.title = "APRS · ${position.callsign}"
                    marker.snippet = position.comment
                    map.overlays.add(marker)
                }
                positioned.forEach { node ->
                    val pos = node.position ?: return@forEach
                    val marker = Marker(map)
                    marker.position = GeoPoint(pos.latitude, pos.longitude)
                    marker.title = node.displayName
                    marker.snippet = listOfNotNull(
                        node.snr?.let { "SNR %.1f".format(it) },
                        node.batteryPercent?.let { "Batt $it%" },
                    ).joinToString(" · ")
                    map.overlays.add(marker)
                }
                positioned.firstOrNull()?.position?.let {
                    map.controller.setCenter(GeoPoint(it.latitude, it.longitude))
                }
                if (map.overlays.none { it is CopyrightOverlay }) {
                    map.overlays.add(CopyrightOverlay(context))
                }
                map.invalidate()
            },
        )
        Text(
            "© OpenStreetMap contributors",
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                .clickable {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")),
                    )
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
        }
        DisposableEffect(Unit) {
            onDispose { }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioScreen(
    viewModel: MeshViewModel,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenBridge: () -> Unit = {},
    onOpenFirmware: () -> Unit = {},
    onOpenField: () -> Unit = {},
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val scanning by viewModel.scanning.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val usbDevices by viewModel.usbDevices.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val meshtasticStatus by viewModel.meshtasticStatus.collectAsStateWithLifecycle()
    val meshCoreStatus by viewModel.meshCoreStatus.collectAsStateWithLifecycle()
    val bridge by viewModel.bridgeStatus.collectAsStateWithLifecycle()
    var longName by remember(config.ownerLongName) { mutableStateOf(config.ownerLongName) }
    var shortName by remember(config.ownerShortName) { mutableStateOf(config.ownerShortName) }
    var region by remember(config.regionCode) { mutableStateOf(config.regionCode) }
    var preset by remember(config.modemPreset) { mutableStateOf(config.modemPreset) }
    var hopLimit by remember(config.hopLimit) { mutableIntStateOf(config.hopLimit) }
    var tcpHost by remember { mutableStateOf("192.168.1.1") }
    var role by remember(config.deviceRole) { mutableStateOf(config.deviceRole) }
    var gpsMode by remember(config.gpsMode) { mutableStateOf(config.gpsMode) }
    var wifiSsid by remember(config.wifiSsid) { mutableStateOf(config.wifiSsid) }
    var wifiPsk by remember { mutableStateOf("") }
    var screenOn by remember(config.screenOnSecs) { mutableStateOf(config.screenOnSecs.toString()) }
    var btPin by remember(config.bluetoothPin) { mutableStateOf(config.bluetoothPin.toString()) }
    var telemetry by remember(config.telemetryIntervalSecs) { mutableStateOf(config.telemetryIntervalSecs.toString()) }
    var importUrl by remember { mutableStateOf("") }
    var shareUrl by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Radio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        ConnectionBanner(viewModel)
        MeshtasticLinkText("Ridgelink connects to Meshtastic® radios over BLE, USB serial, and TCP port 4403.")
        Text("MeshCore companion radios can connect over BLE or USB.", style = MaterialTheme.typography.bodySmall)
        Text(MESHTASTIC_AFFILIATION_NOTICE, style = MaterialTheme.typography.bodySmall)
        if (!permissionsGranted) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bluetooth permission is needed to find Meshtastic® and MeshCore radios.")
                    Button(onClick = onRequestPermissions) { Text("Grant permissions") }
                }
            }
        }
        RadioConnectActions(
            scanning = scanning,
            permissionsGranted = permissionsGranted,
            connected = status.phase == ConnectionPhase.CONNECTED || status.phase == ConnectionPhase.RECONNECTING,
            onScan = { if (scanning) viewModel.stopScan() else viewModel.startScan() },
            onSampleMesh = { viewModel.connectSample() },
            onSampleMeshCore = { viewModel.connectSampleMeshCore() },
            onBothSamples = { viewModel.connectBothSamples() },
            onRefreshUsb = { viewModel.refreshUsb() },
            onDisconnect = { viewModel.disconnect() },
        )
        OutlinedTextField(tcpHost, { tcpHost = it }, label = { Text("TCP host") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { viewModel.connectTcp(tcpHost) }) { Text("Connect TCP :4403") }
        val visibleUsb = usbDevices.filter { it.address.isNotBlank() || it.name.isNotBlank() }
        if (visibleUsb.isNotEmpty()) {
            Text("USB serial radios", style = MaterialTheme.typography.titleMedium)
            visibleUsb.forEach { device ->
                Card(Modifier.fillMaxWidth().clickable { viewModel.connectUsb(device) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(device.name.ifBlank { "USB serial radio" }, fontWeight = FontWeight.Medium)
                        Text("${device.protocol.name} · USB ${device.address.ifBlank { "unknown" }}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (devices.isNotEmpty()) {
            Text("Nearby radios", style = MaterialTheme.typography.titleMedium)
            devices.forEach { device ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.connect(device) },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(device.name.ifBlank { device.address.ifBlank { "Nearby radio" } }, fontWeight = FontWeight.Medium)
                        Text(
                            listOfNotNull(device.protocol.name, device.address, device.rssi?.let { "$it dBm" }, if (device.bonded) "bonded" else null)
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Channel bridge", fontWeight = FontWeight.SemiBold)
                Text(if (bridge.bothConnected) "Both radios connected" else "Connect Meshtastic® and MeshCore to bridge")
                Text(if (bridge.enabled) "Relay active · ${bridge.pairs.size} pairs" else "Relay idle · ${bridge.pairs.size} pairs")
                Text(bridge.lastEvent, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onOpenBridge) { Text("Open bridge") }
                OutlinedButton(onClick = onOpenFirmware) { Text("Firmware update") }
                OutlinedButton(onClick = onOpenField) { Text("Field tools") }
            }
        }
        if (meshCoreStatus.phase == ConnectionPhase.CONNECTED) {
            Text("MeshCore", style = MaterialTheme.typography.titleMedium)
            Text(config.ownerLongName.ifBlank { "Companion radio" })
            Button(onClick = { viewModel.sendSelfAdvert() }) { Text("Send advert") }
            Text("Channels", style = MaterialTheme.typography.titleMedium)
            channels.filter { it.protocol == app.ridgelink.core.model.RadioProtocol.MESHCORE }.forEach { channel ->
                ChannelEditor(channel) { viewModel.saveChannel(it) }
            }
        }
        if (meshtasticStatus.phase == ConnectionPhase.CONNECTED) {
            Text("Owner", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(longName, { longName = it }, label = { Text("Long name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(shortName, { shortName = it.take(4) }, label = { Text("Short name") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.saveOwner(longName, shortName) }) { Text("Save owner") }

            Text("Device", style = MaterialTheme.typography.titleMedium)
            EnumPicker(
                label = "Role",
                value = role,
                options = ConfigProtos.Config.DeviceConfig.Role.entries
                    .filter { it != ConfigProtos.Config.DeviceConfig.Role.UNRECOGNIZED }
                    .map { it.name },
                onSelect = { role = it },
            )
            Button(onClick = { viewModel.saveDeviceRole(role) }) { Text("Save device role") }

            Text("Position", style = MaterialTheme.typography.titleMedium)
            EnumPicker(
                label = "GPS mode",
                value = gpsMode,
                options = ConfigProtos.Config.PositionConfig.GpsMode.entries
                    .filter { it != ConfigProtos.Config.PositionConfig.GpsMode.UNRECOGNIZED }
                    .map { it.name },
                onSelect = { gpsMode = it },
            )
            Button(onClick = { viewModel.saveGpsMode(gpsMode) }) { Text("Save GPS mode") }

            Text("Power", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Power saving", modifier = Modifier.weight(1f))
                Switch(checked = config.powerSaving, onCheckedChange = { viewModel.savePowerSaving(it) })
            }

            Text("Network", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wi-Fi", modifier = Modifier.weight(1f))
                Switch(checked = config.wifiEnabled, onCheckedChange = { viewModel.saveNetwork(it, wifiSsid, wifiPsk) })
            }
            OutlinedTextField(wifiSsid, { wifiSsid = it }, label = { Text("Wi-Fi SSID") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(wifiPsk, { wifiPsk = it }, label = { Text("Wi-Fi PSK") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.saveNetwork(config.wifiEnabled, wifiSsid, wifiPsk) }) { Text("Save network") }

            Text("Display", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(screenOn, { screenOn = it }, label = { Text("Screen on seconds") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.saveScreenOnSecs(screenOn.toIntOrNull() ?: config.screenOnSecs) }) { Text("Save display") }

            Text("Bluetooth", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Bluetooth enabled", modifier = Modifier.weight(1f))
                Switch(checked = config.bluetoothEnabled, onCheckedChange = { viewModel.saveBluetooth(it, btPin.toIntOrNull() ?: 0) })
            }
            OutlinedTextField(btPin, { btPin = it }, label = { Text("Fixed PIN") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.saveBluetooth(config.bluetoothEnabled, btPin.toIntOrNull() ?: 0) }) { Text("Save Bluetooth") }

            Text("LoRa", style = MaterialTheme.typography.titleMedium)
            EnumPicker(
                label = "Region",
                value = region,
                options = ConfigProtos.Config.LoRaConfig.RegionCode.entries
                    .filter { it != ConfigProtos.Config.LoRaConfig.RegionCode.UNRECOGNIZED }
                    .map { it.name },
                onSelect = { region = it },
            )
            EnumPicker(
                label = "Modem preset",
                value = preset,
                options = ConfigProtos.Config.LoRaConfig.ModemPreset.entries
                    .filter { it != ConfigProtos.Config.LoRaConfig.ModemPreset.UNRECOGNIZED }
                    .map { it.name },
                onSelect = { preset = it },
            )
            OutlinedTextField(
                value = hopLimit.toString(),
                onValueChange = { hopLimit = it.toIntOrNull()?.coerceIn(1, 7) ?: hopLimit },
                label = { Text("Hop limit") },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { viewModel.saveRadio(region, preset, hopLimit) }) { Text("Save radio settings") }

            Text("Modules", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MQTT", modifier = Modifier.weight(1f))
                Switch(checked = config.mqttEnabled, onCheckedChange = { viewModel.saveMqtt(it) })
            }
            OutlinedTextField(telemetry, { telemetry = it }, label = { Text("Telemetry interval seconds") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.saveTelemetryInterval(telemetry.toIntOrNull() ?: 0) }) { Text("Save telemetry") }

            Text("Channels", style = MaterialTheme.typography.titleMedium)
            config.channels.forEach { channel ->
                ChannelEditor(channel) { viewModel.saveChannel(it) }
            }
            Button(onClick = { shareUrl = viewModel.channelShareUrl() }) { Text("Share channels") }
            shareUrl?.let { url ->
                Text(url, style = MaterialTheme.typography.bodySmall)
                Image(
                    bitmap = QrBitmaps.encode(url).asImageBitmap(),
                    contentDescription = "Channel share QR",
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }
            OutlinedTextField(importUrl, { importUrl = it }, label = { Text("Import meshtastic.org/e/ URL") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.importChannelUrl(importUrl) }) { Text("Import channel URL") }
        }
        Text(
            "USB serial and TCP use Meshtastic® stream framing. Sample modes explore both radio families without hardware.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onOpenAbout) { Text("About and legal") }
        OutlinedButton(onClick = onOpenAbout) { Text("Send debug log") }
    }
}

@Composable
private fun ChannelEditor(channel: MeshChannel, onSave: (MeshChannel) -> Unit) {
    var name by remember(channel) { mutableStateOf(channel.name) }
    var psk by remember(channel) { mutableStateOf(channel.psk.toHex()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Channel ${channel.index} · ${channel.role.name.lowercase()}", fontWeight = FontWeight.Medium)
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(psk, { psk = it }, label = { Text("PSK hex") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { onSave(channel.copy(name = name, psk = runCatching { parseHex(psk) }.getOrDefault(channel.psk))) }) {
                Text("Save channel")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracerouteScreen(viewModel: MeshViewModel, nodeNum: Long, onBack: () -> Unit) {
    val result by viewModel.traceroute.collectAsStateWithLifecycle()
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(nodeNum) { viewModel.traceroute(nodeNum) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Traceroute") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("Target ${nodes.firstOrNull { it.nodeNum == nodeNum }?.displayName ?: nodeIdHex(nodeNum)}")
            if (result == null) {
                Text("Waiting for the route reply…")
            } else {
                Text("Towards", style = MaterialTheme.typography.titleMedium)
                result!!.towards.forEach { hop ->
                    Text("${nodes.firstOrNull { it.nodeNum == hop.nodeNum }?.displayName ?: nodeIdHex(hop.nodeNum)} · SNR ${hop.snr ?: "—"}")
                }
                Text("Back", style = MaterialTheme.typography.titleMedium)
                result!!.back.forEach { hop ->
                    Text("${nodes.firstOrNull { it.nodeNum == hop.nodeNum }?.displayName ?: nodeIdHex(hop.nodeNum)} · SNR ${hop.snr ?: "—"}")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioConnectActions(
    scanning: Boolean,
    permissionsGranted: Boolean,
    connected: Boolean,
    onScan: () -> Unit,
    onSampleMesh: () -> Unit,
    onSampleMeshCore: () -> Unit,
    onBothSamples: () -> Unit,
    onRefreshUsb: () -> Unit,
    onDisconnect: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(onClick = onScan, enabled = permissionsGranted) {
            Text(if (scanning) "Stop scan" else "Scan BLE", maxLines = 1, softWrap = false)
        }
        OutlinedButton(onClick = onSampleMesh) { Text("Sample mesh", maxLines = 1, softWrap = false) }
        OutlinedButton(onClick = onSampleMeshCore) { Text("Sample MeshCore", maxLines = 1, softWrap = false) }
        OutlinedButton(onClick = onBothSamples) { Text("Both samples", maxLines = 1, softWrap = false) }
        OutlinedButton(onClick = onRefreshUsb) { Text("Refresh USB", maxLines = 1, softWrap = false) }
        if (connected) {
            OutlinedButton(onClick = onDisconnect) { Text("Disconnect", maxLines = 1, softWrap = false) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnumPicker(label: String, value: String, options: List<String>, onSelect: (String) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = option == value,
                    onClick = { onSelect(option) },
                    label = { Text(option.replace('_', ' ')) },
                )
            }
        }
    }
}

@Composable
private fun ChatRow(title: String, subtitle: String, meta: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(meta, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun NodeRow(node: MeshNode, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(node.displayName + if (node.isLocal) " · you" else "", fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(
                    node.lastHeardEpochSec?.let { "Heard ${formatTime(it * 1000)}" },
                    node.snr?.let { "SNR %.1f dB".format(it) },
                    node.batteryPercent?.let { if (it > 100) "Powered" else "Batt $it%" },
                    node.hopsAway?.let { "$it hops" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, nodes: List<MeshNode>) {
    val sender = nodes.firstOrNull { it.nodeNum == message.fromNode }?.displayName ?: nodeIdHex(message.fromNode)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start,
    ) {
        Card {
            Column(Modifier.padding(10.dp)) {
                if (!message.outgoing) {
                    Text(sender, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
                Text(message.text)
                Text(
                    buildString {
                        append(formatTime(message.timestampEpochMs))
                        append(" · ")
                        append(message.status.name.lowercase())
                        if (message.retryCount > 0) append(" · retry ${message.retryCount}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun EmptyHint(text: String, onNeedRadio: () -> Unit) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text)
        Button(onClick = onNeedRadio) { Text("Open radio") }
    }
}

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))
