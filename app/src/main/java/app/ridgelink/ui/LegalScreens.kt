package app.ridgelink.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider

const val MESHTASTIC_TRADEMARK_NOTICE =
    "Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk."

const val MESHTASTIC_AFFILIATION_NOTICE =
    "This project is not affiliated with or endorsed by the Meshtastic project."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
    viewModel: MeshViewModel,
) {
    val context = LocalContext.current
    var includeMessageText by remember { mutableStateOf(viewModel.includeDebugMessageText()) }
    var debugStatus by remember { mutableStateOf("Debug logs stay on this device until you share them.") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About and legal") },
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
            Text("Ridgelink", style = MaterialTheme.typography.headlineSmall)
            Text("Original mesh-radio client for Android, with desktop and web companions. Licensed under the GNU GPL v3.0 or later.")
            MeshtasticLinkText("Compatible with Meshtastic® radios over Bluetooth LE, USB serial, and TCP.")
            Text("Also connects to MeshCore companion radios over BLE and USB.")
            Text("Ridgelink can bridge selected channels between the two radio families and download official Meshtastic firmware from GitHub. Firmware flashing can brick a radio.")
            Text("Reticulum / LXMF, voice notes, wardriving, and APRS are included. APRS transmit stays blocked until a licensed callsign is confirmed.")
            Text("The desktop client shares the same core and protocol modules. The web client covers chats and radio settings in Chromium browsers.")
            Text("Ridgelink is not affiliated with the Reticulum project.")
            Text(MESHTASTIC_TRADEMARK_NOTICE)
            Text(MESHTASTIC_AFFILIATION_NOTICE)
            Text("Ridgelink is not affiliated with MeshCore.")
            Text(
                "OpenFreeMap © OpenMapTiles Data from OpenStreetMap",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://openfreemap.org")),
                    )
                },
            )
            Text(
                "Map data © OpenStreetMap contributors",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")),
                    )
                },
            )
            Text(
                "Source: https://github.com/notoryxappdev/Notoryx-Ridgelink",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/notoryxappdev/Notoryx-Ridgelink")),
                    )
                },
            )
            Text(
                "Open-source licenses",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenLicenses),
            )
            Text("Send debug log", style = MaterialTheme.typography.titleMedium)
            Text("Ridgelink keeps a rolling local log of connection events and raw radio frames. Message text is redacted unless you turn the toggle on. Nothing is uploaded automatically.")
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Include message text in the export", modifier = Modifier.weight(1f).padding(end = 8.dp))
                Switch(
                    checked = includeMessageText,
                    onCheckedChange = { enabled ->
                        includeMessageText = enabled
                        viewModel.setIncludeDebugMessageText(enabled)
                    },
                )
            }
            Button(
                onClick = {
                    runCatching {
                        val zip = viewModel.exportDebugZip()
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            zip,
                        )
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Send debug log"))
                        debugStatus = "Share sheet opened for ${zip.name}. The zip stays local unless you send it."
                    }.onFailure { error ->
                        debugStatus = error.message ?: "Could not export the debug log."
                    }
                },
            ) { Text("Send debug log") }
            Text(debugStatus, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val notices = remember {
        context.assets.open("third_party_notices.txt").bufferedReader().use { it.readText() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Open-source licenses") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Text(
            notices,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun MeshtasticLinkText(text: String) {
    val context = LocalContext.current
    val annotated = buildAnnotatedString {
        val mark = "Meshtastic®"
        val start = text.indexOf(mark)
        if (start < 0) {
            append(text)
        } else {
            append(text.substring(0, start))
            pushStringAnnotation("url", "https://meshtastic.org")
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            ) {
                append(mark)
            }
            pop()
            append(text.substring(start + mark.length))
        }
    }
    ClickableText(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        onClick = { offset ->
            annotated.getStringAnnotations("url", offset, offset).firstOrNull()?.let {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.item)))
            }
        },
    )
}
