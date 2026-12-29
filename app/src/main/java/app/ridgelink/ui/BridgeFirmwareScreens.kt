package app.ridgelink.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ridgelink.core.bridge.BridgePair
import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ConnectionPhase
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.firmware.FLASH_WARNING

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BridgeScreen(viewModel: MeshViewModel, onBack: () -> Unit) {
    val mesh by viewModel.meshtasticStatus.collectAsStateWithLifecycle()
    val core by viewModel.meshCoreStatus.collectAsStateWithLifecycle()
    val bridge by viewModel.bridgeStatus.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val meshChannels = channels.filter { it.protocol == RadioProtocol.MESHTASTIC && it.role != ChannelRole.DISABLED }
    val coreChannels = channels.filter { it.protocol == RadioProtocol.MESHCORE && it.role != ChannelRole.DISABLED }
    var meshIndex by remember { mutableIntStateOf(meshChannels.firstOrNull()?.index ?: 0) }
    var coreIndex by remember { mutableIntStateOf(coreChannels.firstOrNull()?.index ?: 0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Channel bridge") },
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
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MeshtasticLinkText("Bridge selected channels between Meshtastic® and MeshCore when both radios are connected.")
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Bridge status", fontWeight = FontWeight.SemiBold)
                    Text(if (bridge.bothConnected) "Both radios connected" else "Waiting for both radios")
                    Text("Meshtastic®: ${mesh.message}")
                    Text("MeshCore: ${core.message}")
                    Text(if (bridge.enabled) "Relay active" else "Relay idle")
                    Text("Relayed ${bridge.relayed} · duplicates ${bridge.droppedDuplicates} · loops ${bridge.droppedLoops}")
                    Text(bridge.lastEvent, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enable bridge", modifier = Modifier.weight(1f))
                Switch(checked = bridge.armed, onCheckedChange = { viewModel.setBridgeEnabled(it) })
            }
            Text("Channel pairs", style = MaterialTheme.typography.titleMedium)
            Text("Meshtastic® channel", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                meshChannels.forEach { channel ->
                    FilterChip(selected = meshIndex == channel.index, onClick = { meshIndex = channel.index }, label = { Text(channel.displayName) })
                }
            }
            Text("MeshCore channel", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                coreChannels.forEach { channel ->
                    FilterChip(selected = coreIndex == channel.index, onClick = { coreIndex = channel.index }, label = { Text(channel.displayName) })
                }
            }
            Button(
                onClick = {
                    viewModel.setBridgePairs(bridge.pairs + BridgePair(meshIndex, coreIndex))
                },
                enabled = mesh.phase == ConnectionPhase.CONNECTED && core.phase == ConnectionPhase.CONNECTED,
            ) { Text("Add channel pair") }
            bridge.pairs.forEach { pair ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Meshtastic® ch${pair.meshtasticChannel} ↔ MeshCore ch${pair.meshCoreChannel}", modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { viewModel.setBridgePairs(bridge.pairs - pair) }) { Text("Remove") }
                    }
                }
            }
            OutlinedButton(onClick = { viewModel.connectBothSamples() }) { Text("Connect both samples") }
            OutlinedButton(onClick = { viewModel.injectSampleBridgeTraffic() }) { Text("Send sample bridge traffic") }
            Text(
                "Relayed messages are prefixed with the sender name. Duplicate and looped copies are dropped.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirmwareScreen(viewModel: MeshViewModel, onBack: () -> Unit) {
    val firmware by viewModel.firmwareState.collectAsStateWithLifecycle()
    var confirmOpen by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refreshFirmwareBoard() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Firmware update") },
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
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MeshtasticLinkText("Update Meshtastic® firmware for supported boards.")
            Text(FLASH_WARNING, color = MaterialTheme.colorScheme.error)
            Text(firmware.message)
            firmware.board?.let { board ->
                Text("Board ${board.boardId} · ${board.platform} · ${board.family.name}")
                Text("Method: ${firmware.method.name.lowercase().replace('_', ' ')}")
            }
            firmware.release?.let { Text("Release ${it.tag}") }
            firmware.fileName?.let { Text("Image $it") }
            firmware.sha256Hex?.let { Text("SHA-256 $it", style = MaterialTheme.typography.bodySmall) }
            if (firmware.busy || firmware.progress > 0f) {
                LinearProgressIndicator(progress = { firmware.progress }, modifier = Modifier.fillMaxWidth())
            }
            Button(onClick = { viewModel.refreshFirmwareBoard(); viewModel.checkFirmwareRelease() }, enabled = !firmware.busy) {
                Text("Check official release")
            }
            Button(onClick = { viewModel.downloadFirmware() }, enabled = !firmware.busy && firmware.board != null) {
                Text("Download firmware")
            }
            Button(
                onClick = { confirmOpen = true },
                enabled = !firmware.busy && firmware.fileName != null,
            ) { Text("Install firmware") }
            firmware.uf2Steps.forEach { step -> Text("• $step") }
            Text(
                "Ridgelink does not redistribute firmware. Images come from https://github.com/meshtastic/firmware/releases.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (confirmOpen) {
        AlertDialog(
            onDismissRequest = { confirmOpen = false },
            title = { Text("Confirm firmware flash") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(FLASH_WARNING)
                    Text("Board: ${firmware.board?.boardId ?: "unknown"}")
                    Text("File: ${firmware.fileName ?: "none"}")
                    Text("Method: ${firmware.method.name}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = accepted, onCheckedChange = { accepted = it })
                        Text("I understand this can brick the radio.", modifier = Modifier.weight(1f))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmOpen = false
                        viewModel.installFirmware(accepted)
                    },
                    enabled = accepted,
                ) { Text("Flash now") }
            },
            dismissButton = {
                TextButton(onClick = { confirmOpen = false }) { Text("Cancel") }
            },
        )
    }
}
