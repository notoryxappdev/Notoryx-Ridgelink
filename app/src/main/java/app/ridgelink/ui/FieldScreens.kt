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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ridgelink.core.aprs.AprsLicense

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FieldScreen(viewModel: MeshViewModel, onBack: () -> Unit) {
    val reticulum by viewModel.reticulum.collectAsStateWithLifecycle()
    val wardrive by viewModel.wardrive.collectAsStateWithLifecycle()
    val points by viewModel.wardrivePoints.collectAsStateWithLifecycle()
    val voice by viewModel.voice.collectAsStateWithLifecycle()
    val notes by viewModel.voiceNotes.collectAsStateWithLifecycle()
    val license by viewModel.aprsLicense.collectAsStateWithLifecycle()
    val aprsStatus by viewModel.aprsStatus.collectAsStateWithLifecycle()
    val aprsPositions by viewModel.aprsPositions.collectAsStateWithLifecycle()
    var host by remember { mutableStateOf("127.0.0.1") }
    var lxmf by remember { mutableStateOf("") }
    var callsign by remember(license.callsign) { mutableStateOf(license.callsign) }
    var licensed by remember(license.confirmedLicensed) { mutableStateOf(license.confirmedLicensed) }
    var aprsTo by remember { mutableStateOf("") }
    var aprsText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Field tools") },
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
            Text("Reticulum / LXMF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(reticulum.status)
            Text("Identity ${reticulum.identityHex.take(16)}", style = MaterialTheme.typography.bodySmall)
            Text("LXMF destination ${reticulum.destinationHex}", style = MaterialTheme.typography.bodySmall)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { viewModel.connectSampleReticulum() }) { Text("Sample Reticulum", maxLines = 1, softWrap = false) }
                OutlinedButton(onClick = { viewModel.disconnectReticulum() }) { Text("Disconnect", maxLines = 1, softWrap = false) }
            }
            OutlinedTextField(host, { host = it }, label = { Text("Reticulum TCP host") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { viewModel.connectTcpReticulum(host) }) { Text("Connect TCP :4242") }
            reticulum.peers.forEach { peer ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${peer.name} · ${peer.hashHex.take(12)}")
                        OutlinedTextField(lxmf, { lxmf = it }, label = { Text("LXMF message") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            if (lxmf.isNotBlank()) {
                                viewModel.sendLxmf(peer.hashHex, lxmf.trim())
                                lxmf = ""
                            }
                        }) { Text("Send LXMF") }
                    }
                }
            }

            Text("Voice over LoRa", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(voice.message)
            Button(onClick = { viewModel.recordAndSendVoice() }, enabled = !voice.recording) { Text("Record and send voice note") }
            notes.take(6).forEach { note ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (note.outgoing) "Outgoing note" else "Note from ${note.fromNode}", modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { viewModel.playVoice(note) }) { Text("Play") }
                    }
                }
            }

            Text("Wardriving", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(wardrive.message)
            Text("${points.size} coverage points")
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { if (wardrive.running) viewModel.stopWardrive() else viewModel.startWardrive() }) {
                    Text(if (wardrive.running) "Stop wardrive" else "Start wardrive", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = { viewModel.clearWardrive() }) { Text("Clear log", maxLines = 1, softWrap = false) }
            }

            Text("APRS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(AprsLicense.GATE_TEXT, color = MaterialTheme.colorScheme.error)
            Text(aprsStatus)
            OutlinedTextField(callsign, { callsign = it.uppercase() }, label = { Text("Callsign") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = licensed, onCheckedChange = { licensed = it })
                Text("I hold a valid amateur radio license for this callsign.", modifier = Modifier.weight(1f))
            }
            Button(onClick = { viewModel.saveAprsLicense(callsign, licensed) }) { Text("Save license gate") }
            Button(onClick = { viewModel.sendAprsPosition() }, enabled = license.canTransmit) { Text("Send APRS position") }
            OutlinedTextField(aprsTo, { aprsTo = it.uppercase() }, label = { Text("APRS addressee") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(aprsText, { aprsText = it }, label = { Text("APRS message") }, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { viewModel.sendAprsMessage(aprsTo, aprsText) },
                enabled = license.canTransmit && aprsTo.isNotBlank() && aprsText.isNotBlank(),
            ) { Text("Send APRS message") }
            Text("${aprsPositions.size} APRS positions heard")
            aprsPositions.take(8).forEach { position ->
                Text("${position.callsign} · ${"%.4f".format(position.point.latitude)}, ${"%.4f".format(position.point.longitude)} · ${position.comment}")
            }
        }
    }
}
