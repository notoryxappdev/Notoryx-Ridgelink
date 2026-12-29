package app.ridgelink.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

const val MESHTASTIC_TRADEMARK_NOTICE =
    "Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk."

const val MESHTASTIC_AFFILIATION_NOTICE =
    "This project is not affiliated with or endorsed by the Meshtastic project."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit, onOpenLicenses: () -> Unit) {
    val context = LocalContext.current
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
