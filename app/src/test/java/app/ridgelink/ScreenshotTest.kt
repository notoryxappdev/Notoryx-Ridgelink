package app.ridgelink

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.ridgelink.ui.PreviewChats
import app.ridgelink.ui.PreviewMap
import app.ridgelink.ui.PreviewNodes
import app.ridgelink.ui.PreviewRadio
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
    fun map() {
        paparazzi.snapshot { PreviewMap() }
    }

    @Test
    fun radio() {
        paparazzi.snapshot { PreviewRadio() }
    }
}
