package app.ridgelink.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ridgelink.desktop.DesktopController
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI

const val MESHTASTIC_TRADEMARK_NOTICE =
    "Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk."

const val MESHTASTIC_AFFILIATION_NOTICE =
    "This project is not affiliated with or endorsed by the Meshtastic project."

@Composable
fun AboutPane(controller: DesktopController, onOpenLicenses: () -> Unit) {
    var includeMessageText by remember { mutableStateOf(controller.includeDebugMessageText()) }
    var debugStatus by remember { mutableStateOf("Debug logs stay on this computer until you save them.") }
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
        Text("Send debug log", style = MaterialTheme.typography.titleMedium)
        Text("Ridgelink keeps a rolling local log of connection events and raw radio frames. Message text is redacted unless you turn the toggle on. Nothing is uploaded automatically.")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Include message text in the export")
            Switch(
                checked = includeMessageText,
                onCheckedChange = { enabled ->
                    includeMessageText = enabled
                    controller.setIncludeDebugMessageText(enabled)
                },
            )
        }
        Button(
            onClick = {
                val target = chooseDebugZip()
                if (target == null) {
                    debugStatus = "Save cancelled. Nothing was written or uploaded."
                } else {
                    runCatching { controller.exportDebugZip(target) }
                        .onSuccess { debugStatus = "Saved ${target.absolutePath}. Nothing was uploaded." }
                        .onFailure { error -> debugStatus = error.message ?: "Could not save the debug log." }
                }
            },
        ) { Text("Send debug log") }
        Text(debugStatus, style = MaterialTheme.typography.bodySmall)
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

private fun chooseDebugZip(): File? {
    val dialog = FileDialog(null as Frame?, "Save debug log", FileDialog.SAVE)
    dialog.file = "ridgelink-debug.zip"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    val directory = dialog.directory ?: return null
    val file = File(directory, name)
    return if (file.name.endsWith(".zip", ignoreCase = true)) file else File(directory, "$name.zip")
}
