package app.ridgelink.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.MessageStatus

internal object SampleUi {
    val nodes = listOf(
        MeshNode(0x51D6E001, "!51d6e001", "Ridgelink Demo", "RDGE", 1_735_430_000, null, null, 86, 4.1f, 0, GeoPoint(44.9537, -93.0900, 250), isLocal = true),
        MeshNode(0xA11CE001, "!a11ce001", "West 7th Relay", "W7TH", 1_735_429_960, 8.25f, -91, 74, 3.9f, 0, GeoPoint(44.9412, -93.1184, 260)),
        MeshNode(0xB0B00002, "!b0b00002", "Overlook", "OVER", 1_735_429_820, 4.5f, -104, 51, 3.7f, 1, GeoPoint(44.9688, -93.0711, 280)),
        MeshNode(0xC0FFEE03, "!c0ffee03", "River Gauge", "RIVR", 1_735_429_100, -2.0f, -112, 19, 3.4f, 2, GeoPoint(44.9340, -93.0855, 230)),
        MeshNode(0xD00D0004, "!d00d0004", "No Fix Yet", "NFIX", 1_735_429_970, 1.0f, -99, 63, 3.8f, 1, null),
    )
    val channels = listOf(
        MeshChannel(0, "LongFast", ChannelRole.PRIMARY, byteArrayOf(1)),
        MeshChannel(1, "RidgeOps", ChannelRole.SECONDARY, ByteArray(16) { 3 }),
    )
    val messages = listOf(
        ChatMessage("1", ConversationId.channel(0), 0xA11CE001, 0xFFFFFFFF, 0, "Ridge net is up. Anyone copy?", 1_735_430_000_000, false, MessageStatus.RECEIVED, 6.5f),
        ChatMessage("2", ConversationId.direct(0xB0B00002), 0xB0B00002, 0x51D6E001, 0, "Direct check from Overlook.", 1_735_430_010_000, false, MessageStatus.RECEIVED, 4.5f),
        ChatMessage("3", ConversationId.channel(0), 0x51D6E001, 0xFFFFFFFF, 0, "Copy, loud and clear.", 1_735_430_020_000, true, MessageStatus.DELIVERED),
    )
}

@Composable
private fun PreviewScaffold(selected: String, content: @Composable () -> Unit) {
    RidgelinkTheme {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    listOf(
                        "Chats" to Icons.AutoMirrored.Outlined.Chat,
                        "Nodes" to Icons.Outlined.Radio,
                        "Map" to Icons.Outlined.Map,
                        "Radio" to Icons.Outlined.SettingsInputAntenna,
                    ).forEach { (label, icon) ->
                        NavigationBarItem(
                            selected = selected == label,
                            onClick = {},
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            },
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) { content() }
        }
    }
}

@Preview(name = "Chats", showBackground = true, widthDp = 400, heightDp = 820)
@Composable
fun PreviewChats() {
    PreviewScaffold("Chats") {
        ConnectionStatusChip(
            app.ridgelink.core.model.ConnectionStatus(
                phase = app.ridgelink.core.model.ConnectionPhase.CONNECTED,
                message = "Connected",
                firmwareVersion = "2.6.11.sample",
            ),
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Text("Channels", modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        SampleUi.channels.forEach { channel ->
            val last = SampleUi.messages.lastOrNull { it.conversation.key == "ch:${channel.index}" }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(channel.displayName, fontWeight = FontWeight.Medium)
                Text(last?.text ?: "No messages yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Direct messages", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("Overlook", fontWeight = FontWeight.Medium)
            Text("Direct check from Overlook.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Preview(name = "Nodes", showBackground = true, widthDp = 400, heightDp = 820)
@Composable
fun PreviewNodes() {
    PreviewScaffold("Nodes") {
        ConnectionStatusChip(
            app.ridgelink.core.model.ConnectionStatus(
                phase = app.ridgelink.core.model.ConnectionPhase.CONNECTED,
                message = "Connected · Sample mesh",
            ),
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        LazyColumn {
            items(SampleUi.nodes) { node ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(node.displayName + if (node.isLocal) " · you" else "", fontWeight = FontWeight.Medium)
                    Text(
                        listOfNotNull(
                            node.snr?.let { "SNR %.1f dB".format(it) },
                            node.batteryPercent?.let { "Batt $it%" },
                            node.hopsAway?.let { "$it hops" },
                        ).joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Preview(name = "Map", showBackground = true, widthDp = 400, heightDp = 820)
@Composable
fun PreviewMap() {
    RidgelinkTheme {
        MapPreviewSurface(zoom = 10.2, showLabels = false, dark = true)
    }
}

@Preview(name = "Map detail", showBackground = true, widthDp = 400, heightDp = 820)
@Composable
fun PreviewMapDetail() {
    val nodes = app.ridgelink.core.map.DenseMeshSample.nodes()
    RidgelinkTheme {
        MapPreviewSurface(
            zoom = 14.2,
            showLabels = true,
            selected = nodes.first { it.kind == app.ridgelink.core.model.NodeKind.REPEATER && !it.isLocal },
            dark = true,
        )
    }
}

@Preview(name = "Radio", showBackground = true, widthDp = 411, heightDp = 820)
@Composable
fun PreviewRadio() {
    PreviewScaffold("Radio") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Radio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            ConnectionStatusChip(
                app.ridgelink.core.model.ConnectionStatus(
                    phase = app.ridgelink.core.model.ConnectionPhase.CONNECTED,
                    message = "Connected · Sample mesh",
                    firmwareVersion = "2.6.11.sample",
                ),
            )
            RadioConnectActions(
                scanning = false,
                permissionsGranted = true,
                connected = true,
                onScan = {},
                onSampleMesh = {},
                onSampleMeshCore = {},
                onBothSamples = {},
                onRefreshUsb = {},
                onDisconnect = {},
            )
            Text("Owner", style = MaterialTheme.typography.titleMedium)
            Text("Ridgelink Demo · RDGE")
            Text("LoRa", style = MaterialTheme.typography.titleMedium)
            Text("Region US · Preset LONG_FAST · Hop limit 3")
            Text("Channels", style = MaterialTheme.typography.titleMedium)
            SampleUi.channels.forEach { Text("Channel ${it.index} · ${it.displayName}") }
        }
    }
}
