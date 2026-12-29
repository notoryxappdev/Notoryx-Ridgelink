package app.ridgelink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.ridgelink.ui.PreviewChats
import app.ridgelink.ui.PreviewMap
import app.ridgelink.ui.PreviewMapDetail
import app.ridgelink.ui.PreviewNodes
import app.ridgelink.ui.PreviewRadio
import app.ridgelink.ui.RadioConnectActions
import app.ridgelink.ui.RidgelinkTheme
import org.junit.Rule
import org.junit.Test

class ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6,
        theme = "android:Theme.Material.Light.NoActionBar",
    )

    @Test
    fun chats() {
        paparazzi.snapshot { PreviewChats() }
    }

    @Test
    fun nodes() {
        paparazzi.snapshot { PreviewNodes() }
    }

    @Test
    fun mapBefore() {
        paparazzi.snapshot { MapBeforePreview() }
    }

    @Test
    fun map() {
        paparazzi.snapshot { PreviewMap() }
    }

    @Test
    fun mapDetail() {
        paparazzi.snapshot { PreviewMapDetail() }
    }

    @Test
    fun radio() {
        paparazzi.snapshot { PreviewRadio() }
    }

    @Test
    fun radioConnectActionsAtPhoneWidth() {
        paparazzi.snapshot(name = "radio-connect-411") {
            RidgelinkTheme {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
                    OutlinedTextField(
                        value = "192.168.1.1",
                        onValueChange = {},
                        label = { Text("TCP host") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
