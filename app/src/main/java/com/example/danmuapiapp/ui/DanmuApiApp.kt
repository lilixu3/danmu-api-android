package com.example.danmuapiapp.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.example.danmuapiapp.data.service.RuntimeWarmupCoordinator
import com.example.danmuapiapp.ui.component.GlassBottomNavigationBar
import com.example.danmuapiapp.ui.component.AppGlassSurface
import com.example.danmuapiapp.ui.navigation.CoreRoute
import com.example.danmuapiapp.ui.navigation.Screen
import com.example.danmuapiapp.ui.navigation.SettingsRoute
import com.example.danmuapiapp.ui.navigation.ToolRoute
import com.example.danmuapiapp.ui.screen.apitest.ApiTestScreen
import com.example.danmuapiapp.ui.screen.cache.CacheManagementScreen
import com.example.danmuapiapp.ui.screen.config.ConfigScreen
import com.example.danmuapiapp.ui.screen.console.ConsoleScreen
import com.example.danmuapiapp.ui.screen.core.CoreScreen
import com.example.danmuapiapp.ui.screen.core.CoreViewModel
import com.example.danmuapiapp.ui.screen.core.PullRequestLabScreen
import com.example.danmuapiapp.ui.screen.deviceaccess.DeviceAccessScreen
import com.example.danmuapiapp.ui.screen.diagnostics.DiagnosticsScreen
import com.example.danmuapiapp.ui.screen.download.DanmuDownloadScreen
import com.example.danmuapiapp.ui.screen.home.HomeScreen
import com.example.danmuapiapp.ui.screen.localdanmu.LocalDanmuScreen
import com.example.danmuapiapp.ui.screen.push.PushDanmuScreen
import com.example.danmuapiapp.ui.screen.records.RequestRecordsScreen
import com.example.danmuapiapp.ui.screen.settings.AboutScreen
import com.example.danmuapiapp.ui.screen.settings.AdminModeScreen
import com.example.danmuapiapp.ui.screen.settings.BackupRestoreScreen
import com.example.danmuapiapp.ui.screen.settings.DownloadSettingsScreen
import com.example.danmuapiapp.ui.screen.settings.DownloadUpdateSettingsScreen
import com.example.danmuapiapp.ui.screen.settings.GithubTokenScreen
import com.example.danmuapiapp.ui.screen.settings.ProxySettingsScreen
import com.example.danmuapiapp.ui.screen.tools.SourceProbeScreen
import com.example.danmuapiapp.ui.screen.settings.NetworkSettingsScreen
import com.example.danmuapiapp.ui.screen.settings.RuntimeAndDirScreen
import com.example.danmuapiapp.ui.screen.settings.ServiceConfigScreen
import com.example.danmuapiapp.ui.screen.settings.SettingsHubScreen
import com.example.danmuapiapp.ui.screen.settings.CompatModeSettingsScreen
import com.example.danmuapiapp.ui.screen.settings.ThemeDisplayScreen
import com.example.danmuapiapp.ui.screen.settings.VideoShellInjectionSettingsScreen
import com.example.danmuapiapp.ui.screen.settings.PlayerOverlayScreen
import com.example.danmuapiapp.ui.screen.settings.WorkDirScreen
import com.example.danmuapiapp.ui.screen.tools.ToolsScreen
import com.example.danmuapiapp.ui.screen.tools.TunnelScreen
import com.example.danmuapiapp.ui.screen.tools.TunnelSettingsScreen
import com.example.danmuapiapp.ui.startup.StartupPermissionGateHost
import com.example.danmuapiapp.ui.theme.GlassBackdropScene
import com.example.danmuapiapp.ui.theme.LocalAppDarkTheme
import com.example.danmuapiapp.ui.theme.LocalGlassMaterial
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

private fun NavController.navigateToTopLevelRoute(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun DanmuApiApp(
    startupUiState: RuntimeWarmupCoordinator.UiState = RuntimeWarmupCoordinator.UiState.Ready
) {
    when (startupUiState) {
        RuntimeWarmupCoordinator.UiState.Ready -> StartupPermissionGateHost {
            DanmuApiMainContent()
        }

        is RuntimeWarmupCoordinator.UiState.Running -> StartupWarmupOverlay(
            title = startupUiState.title,
            detail = startupUiState.detail
        )

        RuntimeWarmupCoordinator.UiState.NotStarted -> StartupWarmupOverlay(
            title = "正在准备首页",
            detail = "请稍候，马上进入"
        )
    }
}

@Composable
private fun StartupWarmupOverlay(title: String, detail: String) {
    GlassBackdropScene(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            AppGlassSurface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(min = 240.dp, max = 520.dp)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Autorenew,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        CircularProgressIndicator(
                            strokeWidth = 2.4.dp,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Start
                        )
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Start
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DanmuApiMainContent() {
    // 与 Flutter 的 IndexedStack 一样：进入首页时就准备核心页，并在切换页面时保留状态。
    val coreViewModel: CoreViewModel = hiltViewModel()
    val navController = rememberNavController()
    com.example.danmuapiapp.ui.component.GithubQuotaNoticeHost(coreViewModel.githubApiQuota) {
        navController.navigate(SettingsRoute.GithubToken) { launchSingleTop = true }
    }
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    // 底栏单开玻璃时也需要记录页面 backdrop（底栏要折射页面内容）。
    val glassEnabled = LocalGlassMaterial.current.glassAnywhere
    val legacyShellBackground = if (!glassEnabled && LocalAppDarkTheme.current) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        null
    }
    // Both material modes use the same floating bar geometry. The preference
    // only changes whether that bar refracts the backdrop.
    val showBottomBar = currentDestination.isTopLevelDestination()
    val recordBackdrop = showBottomBar && glassEnabled
    val pageBackdrop = rememberLayerBackdrop()
    val pageFocus = remember { FocusRequester() }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(pageFocus).focusRestorer().focusGroup()
                .then(
                    if (recordBackdrop) {
                        Modifier.layerBackdrop(pageBackdrop)
                    } else {
                        Modifier
                    }
                )
        ) {
            GlassBackdropScene(
                modifier = Modifier.fillMaxSize(),
                solidBackgroundColor = legacyShellBackground
            ) {
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground
                ) {
                    NavHost(
                    navController = navController,
                    startDestination = Screen.Home.route,
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                if (showBottomBar) {
                                    WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                                } else {
                                    WindowInsetsSides.Horizontal + WindowInsetsSides.Vertical
                                }
                            )
                        ),
                    enterTransition = {
                        fadeIn(animationSpec = tween(200)) +
                            slideInHorizontally(animationSpec = tween(200)) { it / 6 }
                    },
                    exitTransition = {
                        fadeOut(animationSpec = tween(200))
                    },
                    popEnterTransition = {
                        fadeIn(animationSpec = tween(200))
                    },
                    popExitTransition = {
                        fadeOut(animationSpec = tween(200)) +
                            slideOutHorizontally(animationSpec = tween(200)) { it / 6 }
                    }
                ) {
            composable(Screen.Home.route) {
                HomeScreen(
                    onOpenDanmuDownload = { navController.navigate(ToolRoute.DanmuDownload) },
                    onOpenCacheManagement = { navController.navigate(ToolRoute.CacheManagement) },
                    onOpenCoreManagement = {
                        navController.navigateToTopLevelRoute(Screen.Core.route)
                    },
                    onOpenAnnouncementRoute = { route ->
                        val isTopLevelRoute = Screen.entries.any { screen -> screen.route == route }
                        if (isTopLevelRoute) {
                            navController.navigateToTopLevelRoute(route)
                        } else {
                            navController.navigate(route) {
                                launchSingleTop = true
                            }
                        }
                    }
                )
            }
            composable(Screen.Core.route) {
                CoreScreen(
                    viewModel = coreViewModel,
                    onOpenPullRequestLab = { variant ->
                        navController.navigate(CoreRoute.pullRequestLab(variant.key))
                    }
                )
            }
            composable(
                route = CoreRoute.PullRequestLab,
                arguments = listOf(navArgument("variant") { type = NavType.StringType })
            ) {
                PullRequestLabScreen(onBack = { navController.popBackStack() })
            }
            composable(Screen.Tools.route) {
                ToolsScreen(
                    onOpenApiTest = { navController.navigate(ToolRoute.ApiTest) },
                    onOpenPushDanmu = { navController.navigate(ToolRoute.PushDanmu) },
                    onOpenDanmuDownload = { navController.navigate(ToolRoute.DanmuDownload) },
                    onOpenLocalDanmu = { navController.navigate(ToolRoute.LocalDanmu) },
                    onOpenRequestRecords = { navController.navigate(ToolRoute.RequestRecords) },
                    onOpenConsole = { navController.navigate(ToolRoute.Console) },
                    onOpenConfig = { navController.navigate(ToolRoute.Config) },
                    onOpenDeviceAccess = { navController.navigate(ToolRoute.DeviceAccess) },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) },
                    onOpenCacheManagement = { navController.navigate(ToolRoute.CacheManagement) },
                    onOpenDiagnostics = { navController.navigate(ToolRoute.Diagnostics) },
                    onOpenSourceProbe = { navController.navigate(ToolRoute.SourceProbe) },
                    onOpenTunnel = { navController.navigate(ToolRoute.Tunnel) }
                )
            }
            composable(Screen.Settings.route) {
                SettingsHubScreen(
                    onOpenRuntimeAndDir = { navController.navigate(SettingsRoute.RuntimeAndDir) },
                    onOpenCompatMode = { navController.navigate(SettingsRoute.CompatMode) },
                    onOpenThemeDisplay = { navController.navigate(SettingsRoute.ThemeDisplay) },
                    onOpenWorkDir = { navController.navigate(SettingsRoute.WorkDir) },
                    onOpenServiceConfig = { navController.navigate(SettingsRoute.ServiceConfig) },
                    onOpenDanmuDownload = { navController.navigate(SettingsRoute.DanmuDownload) },
                    onOpenDownloadUpdate = { navController.navigate(SettingsRoute.DownloadUpdate) },
                    onOpenVideoShellInjection = { navController.navigate(SettingsRoute.VideoShellInjection) },
                    onOpenPlayerOverlay = { navController.navigate(SettingsRoute.PlayerOverlay) },
                    onOpenNetwork = { navController.navigate(SettingsRoute.Network) },
                    onOpenBackupRestore = { navController.navigate(SettingsRoute.BackupRestore) },
                    onOpenGithubToken = { navController.navigate(SettingsRoute.GithubToken) },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) },
                    onOpenAbout = { navController.navigate(SettingsRoute.About) }
                )
            }

            composable(SettingsRoute.RuntimeAndDir) {
                RuntimeAndDirScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.CompatMode) {
                CompatModeSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.ThemeDisplay) {
                ThemeDisplayScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.WorkDir) {
                WorkDirScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.ServiceConfig) {
                ServiceConfigScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.DanmuDownload) {
                DownloadSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.DownloadUpdate) {
                DownloadUpdateSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.VideoShellInjection) {
                VideoShellInjectionSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenRunMode = { navController.navigate(SettingsRoute.RuntimeAndDir) }
                )
            }
            composable(SettingsRoute.PlayerOverlay) {
                PlayerOverlayScreen(
                    onBack = { navController.popBackStack() },
                    onOpenRunMode = { navController.navigate(SettingsRoute.RuntimeAndDir) }
                )
            }
            composable(SettingsRoute.Network) {
                NetworkSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.Proxy) {
                ProxySettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.GithubToken) {
                GithubTokenScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.BackupRestore) {
                BackupRestoreScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.AdminMode) {
                AdminModeScreen(onBack = { navController.popBackStack() })
            }
            composable(SettingsRoute.About) {
                AboutScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.Console) {
                ConsoleScreen(
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) }
                )
            }
            composable(ToolRoute.ApiTest) {
                ApiTestScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.PushDanmu) {
                PushDanmuScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.DanmuDownload) {
                DanmuDownloadScreen(
                    onBack = { navController.popBackStack() },
                    onOpenDownloadSettings = { navController.navigate(SettingsRoute.DanmuDownload) }
                )
            }
            composable(ToolRoute.LocalDanmu) {
                LocalDanmuScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) },
                    onOpenConfig = { navController.navigate(ToolRoute.Config) }
                )
            }
            composable(ToolRoute.RequestRecords) {
                RequestRecordsScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.Config) {
                ConfigScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) }
                )
            }
            composable(ToolRoute.DeviceAccess) {
                DeviceAccessScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) }
                )
            }
            composable(ToolRoute.CacheManagement) {
                CacheManagementScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAdminMode = { navController.navigate(SettingsRoute.AdminMode) }
                )
            }
            composable(ToolRoute.SourceProbe) {
                SourceProbeScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.Diagnostics) {
                DiagnosticsScreen(onBack = { navController.popBackStack() })
            }
            composable(ToolRoute.Tunnel) {
                TunnelScreen(
                    onBack = { navController.popBackStack() },
                    onOpenSettings = { navController.navigate(ToolRoute.TunnelSettings) }
                )
            }
            composable(ToolRoute.TunnelSettings) {
                TunnelSettingsScreen(onBack = { navController.popBackStack() })
            }
                    }
                }
            }
        }
        if (showBottomBar) {
            GlassBottomNavigationBar(
                backdrop = pageBackdrop,
                currentDestination = currentDestination,
                onNavigate = { screen ->
                    navController.navigateToTopLevelRoute(screen.route)
                },
                modifier = Modifier.align(Alignment.BottomCenter).onPreviewKeyEvent { event ->
                    if (event.key != Key.DirectionUp) false
                    else if (event.type == KeyEventType.KeyDown) pageFocus.requestFocus()
                    else event.type == KeyEventType.KeyUp
                }
            )
        }
    }
}

private fun androidx.navigation.NavDestination?.isTopLevelDestination(): Boolean {
    val route = this?.route ?: return false
    return Screen.entries.any { screen -> screen.route == route }
}
