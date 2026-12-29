package app.ridgelink.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.ridgelink.core.model.ConnectionPhase

private data class Dest(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun RidgelinkRoot(
    viewModel: MeshViewModel,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
) {
    val nav = rememberNavController()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val destinations = listOf(
        Dest("chats", "Chats", Icons.AutoMirrored.Outlined.Chat),
        Dest("nodes", "Nodes", Icons.Outlined.Radio),
        Dest("map", "Map", Icons.Outlined.Map),
        Dest("radio", "Radio", Icons.Outlined.SettingsInputAntenna),
    )
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route ?: "chats"
    val hideBar = current.startsWith("chat/") || current.startsWith("node/") ||
        current.startsWith("trace/") || current == "about" || current == "licenses" ||
        current == "bridge" || current == "firmware" || current == "field"

    Scaffold(
        bottomBar = {
            if (!hideBar) {
                NavigationBar {
                    destinations.forEach { dest ->
                        NavigationBarItem(
                            selected = current == dest.route,
                            onClick = {
                                nav.navigate(dest.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = if (status.phase == ConnectionPhase.CONNECTED) "chats" else "radio",
            modifier = Modifier.padding(padding),
        ) {
            composable("chats") {
                ChatsScreen(
                    viewModel = viewModel,
                    onOpen = { nav.navigate("chat/$it") },
                    onNeedRadio = { nav.navigate("radio") },
                )
            }
            composable("chat/{key}") { entry ->
                ConversationScreen(
                    viewModel = viewModel,
                    conversationKey = entry.arguments?.getString("key").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("nodes") {
                NodesScreen(
                    viewModel = viewModel,
                    onOpen = { nav.navigate("node/$it") },
                    onNeedRadio = { nav.navigate("radio") },
                )
            }
            composable("node/{num}") { entry ->
                val num = entry.arguments?.getString("num")?.toLongOrNull() ?: 0L
                NodeDetailScreen(
                    viewModel = viewModel,
                    nodeNum = num,
                    onBack = { nav.popBackStack() },
                    onMessage = { nav.navigate("chat/$it") },
                    onTraceroute = { nav.navigate("trace/$num") },
                )
            }
            composable("trace/{num}") { entry ->
                val num = entry.arguments?.getString("num")?.toLongOrNull() ?: 0L
                TracerouteScreen(viewModel = viewModel, nodeNum = num, onBack = { nav.popBackStack() })
            }
            composable("map") {
                MapScreen(
                    viewModel = viewModel,
                    onMessage = { nav.navigate("chat/$it") },
                    onTraceroute = { nav.navigate("trace/$it") },
                )
            }
            composable("radio") {
                RadioScreen(
                    viewModel = viewModel,
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = onRequestPermissions,
                    onOpenAbout = { nav.navigate("about") },
                    onOpenBridge = { nav.navigate("bridge") },
                    onOpenFirmware = { nav.navigate("firmware") },
                    onOpenField = { nav.navigate("field") },
                )
            }
            composable("field") {
                FieldScreen(viewModel = viewModel, onBack = { nav.popBackStack() })
            }
            composable("bridge") {
                BridgeScreen(viewModel = viewModel, onBack = { nav.popBackStack() })
            }
            composable("firmware") {
                FirmwareScreen(viewModel = viewModel, onBack = { nav.popBackStack() })
            }
            composable("about") {
                AboutScreen(
                    onBack = { nav.popBackStack() },
                    onOpenLicenses = { nav.navigate("licenses") },
                    viewModel = viewModel,
                )
            }
            composable("licenses") {
                LicensesScreen(onBack = { nav.popBackStack() })
            }
        }
    }
}
