package app.ridgelink.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.net.URI

const val MESHTASTIC_TRADEMARK_NOTICE =
    "Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk."

const val MESHTASTIC_AFFILIATION_NOTICE =
    "This project is not affiliated with or endorsed by the Meshtastic project."

@Composable
fun AboutPane(onOpenLicenses: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Ridgelink", style = MaterialTheme.typography.headlineSmall)
        Text("Original desktop mesh-radio client. Licensed under the GNU GPL v3.0 or later.")
        Text("Compatible with Meshtastic® radios over USB serial, TCP, and Bluetooth LE where the desktop OS exposes it.")
        TextButton(onClick = { openUrl("https://meshtastic.org") }) { Text("https://meshtastic.org") }
        Text("Also connects to MeshCore companion radios over USB serial.")
        Text("Ridgelink can bridge selected channels between the two radio families and download official Meshtastic firmware from GitHub. Firmware flashing can brick a radio.")
        Text(MESHTASTIC_TRADEMARK_NOTICE)
        Text(MESHTASTIC_AFFILIATION_NOTICE)
        Text("Ridgelink is not affiliated with MeshCore.")
        TextButton(onClick = { openUrl("https://www.openstreetmap.org/copyright") }) {
            Text("Map data © OpenStreetMap contributors")
        }
        TextButton(onClick = { openUrl("https://github.com/notoryxappdev/Notoryx-Ridgelink") }) {
            Text("Source: https://github.com/notoryxappdev/Notoryx-Ridgelink")
        }
        TextButton(onClick = onOpenLicenses) { Text("Open-source licenses") }
    }
}

@Composable
fun LicensesPane() {
    val notices = remember {
        Thread.currentThread().contextClassLoader
            .getResourceAsStream("third_party_notices.txt")
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: "Third-party notices are missing from this build."
    }
    Text(
        notices,
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        style = MaterialTheme.typography.bodyMedium,
    )
}

fun openUrl(url: String) {
    runCatching {
        if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
    }
}
