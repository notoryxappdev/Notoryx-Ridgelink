package app.ridgelink.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.ridgelink.desktop.ui.DesktopApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

fun main() = application {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val controller = DesktopController(scope)
    Window(
        onCloseRequest = {
            controller.disconnectAll()
            exitApplication()
        },
        title = "Ridgelink",
        state = rememberWindowState(width = 1180.dp, height = 760.dp),
    ) {
        DesktopApp(controller)
    }
}
