package com.example.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.rgb.RgbEdgeOverlayCanvas
import com.example.rgb.RgbEdgeStateCoordinator
import com.example.ui.screens.AssistantHomeScreen
import com.example.ui.screens.CodingStudioScreen
import com.example.ui.screens.DeviceControlScreen
import com.example.ui.screens.DiagnosticsAndPrivacyScreen
import com.example.ui.screens.GeminiApiSettingsScreen
import com.example.ui.screens.LiveScreenDashboard
import com.example.ui.screens.PermissionsDashboardScreen
import com.example.ui.screens.RgbSettingsScreen
import com.example.ui.screens.RootManagementScreen
import com.example.ui.screens.SettingsHubScreen
import com.example.ui.screens.ShizukuManagementScreen
import com.example.ui.screens.SpeakerAuthScreen
import com.example.ui.screens.VoiceAndWakeSettingsScreen
import com.example.ui.viewmodel.AssistantViewModel
import com.example.ui.viewmodel.CodingStudioViewModel
import com.example.ui.viewmodel.DeviceAndScreenViewModel
import com.example.ui.viewmodel.SettingsAndPermissionsViewModel
import kotlinx.serialization.Serializable

@Serializable data object AssistantRoute
@Serializable data object DeviceRoute
@Serializable data object ScreenRoute
@Serializable data object StudioRoute
@Serializable data object SettingsRoute
@Serializable data object GeminiApiSettingsRoute
@Serializable data object VoiceWakeSettingsRoute
@Serializable data object RgbSettingsRoute
@Serializable data object PermissionsSettingsRoute
@Serializable data object ShizukuSettingsRoute
@Serializable data object RootSettingsRoute
@Serializable data object SpeakerAuthSettingsRoute
@Serializable data object DiagnosticsPrivacyRoute

private data class TopLevelTab(
    val route: Any,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

@Composable
fun MayraAppRoot() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = navBackStackEntry?.destination

    val assistantVm: AssistantViewModel = viewModel()
    val deviceAndScreenVm: DeviceAndScreenViewModel = viewModel()
    val codingVm: CodingStudioViewModel = viewModel()
    val settingsVm: SettingsAndPermissionsViewModel = viewModel()
    val rgbState by RgbEdgeStateCoordinator.uiState.collectAsStateWithLifecycle()

    val tabs = listOf(
        TopLevelTab(AssistantRoute, "Assistant", Icons.Default.AutoAwesome, "tab_assistant"),
        TopLevelTab(DeviceRoute, "Device", Icons.Default.PhoneAndroid, "tab_device"),
        TopLevelTab(ScreenRoute, "Screen", Icons.Default.ScreenshotMonitor, "tab_screen"),
        TopLevelTab(StudioRoute, "Studio", Icons.Default.Code, "tab_studio"),
        TopLevelTab(SettingsRoute, "Settings", Icons.Default.Settings, "tab_settings")
    )

    val showTopLevelNav = currentDest?.let { dest ->
        dest.hasRoute<AssistantRoute>() ||
            dest.hasRoute<DeviceRoute>() ||
            dest.hasRoute<ScreenRoute>() ||
            dest.hasRoute<StudioRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: true

    fun navigateTopTab(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (showTopLevelNav && !useRail) {
                        NavigationBar {
                            tabs.forEach { tab ->
                                val selected = currentDest?.hasRoute(tab.route::class) == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTopTab(tab.route) },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (showTopLevelNav && useRail) {
                        NavigationRail {
                            tabs.forEach { tab ->
                                val selected = currentDest?.hasRoute(tab.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTopTab(tab.route) },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = AssistantRoute,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable<AssistantRoute> {
                            AssistantHomeScreen(
                                viewModel = assistantVm,
                                onOpenGeminiSettings = { navController.navigate(GeminiApiSettingsRoute) },
                                onOpenScreenTab = { navigateTopTab(ScreenRoute) }
                            )
                        }
                        composable<DeviceRoute> {
                            DeviceControlScreen(viewModel = deviceAndScreenVm)
                        }
                        composable<ScreenRoute> {
                            LiveScreenDashboard(
                                viewModel = deviceAndScreenVm,
                                onOpenAccessibilitySettings = { settingsVm.openSystemSettings("accessibility") }
                            )
                        }
                        composable<StudioRoute> {
                            CodingStudioScreen(viewModel = codingVm)
                        }
                        composable<SettingsRoute> {
                            SettingsHubScreen(
                                viewModel = settingsVm,
                                onOpenGeminiApi = { navController.navigate(GeminiApiSettingsRoute) },
                                onOpenVoiceWake = { navController.navigate(VoiceWakeSettingsRoute) },
                                onOpenRgbLighting = { navController.navigate(RgbSettingsRoute) },
                                onOpenPermissions = { navController.navigate(PermissionsSettingsRoute) },
                                onOpenShizuku = { navController.navigate(ShizukuSettingsRoute) },
                                onOpenRoot = { navController.navigate(RootSettingsRoute) },
                                onOpenSpeakerAuth = { navController.navigate(SpeakerAuthSettingsRoute) },
                                onOpenDiagnosticsPrivacy = { navController.navigate(DiagnosticsPrivacyRoute) },
                                onOpenScreenTab = { navigateTopTab(ScreenRoute) },
                                onOpenCodingTab = { navigateTopTab(StudioRoute) }
                            )
                        }
                        composable<GeminiApiSettingsRoute> {
                            GeminiApiSettingsScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<VoiceWakeSettingsRoute> {
                            VoiceAndWakeSettingsScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<RgbSettingsRoute> {
                            RgbSettingsScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<PermissionsSettingsRoute> {
                            PermissionsDashboardScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<ShizukuSettingsRoute> {
                            ShizukuManagementScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<RootSettingsRoute> {
                            RootManagementScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<SpeakerAuthSettingsRoute> {
                            SpeakerAuthScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                        composable<DiagnosticsPrivacyRoute> {
                            DiagnosticsAndPrivacyScreen(viewModel = settingsVm, onBack = { navController.popBackStack() })
                        }
                    }
                }
            }
        }

        // Ultra-thin, non-touchable, smooth RGB edge lighting layered cleanly over the app window
        RgbEdgeOverlayCanvas(rgbState = rgbState)
    }
}
