package com.example.danmuapiapp.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.graphics.vector.ImageVector

enum class Screen(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    Home("home", "首页", Icons.Rounded.Home),
    Core("core", "核心", Icons.Rounded.Code),
    Tools("tools", "工具", Icons.Rounded.Build),
    Settings("settings", "设置", Icons.Rounded.Settings)
}

object ToolRoute {
    const val Console = "tool_console"
    const val ApiTest = "tool_api_test"
    const val PushDanmu = "tool_push_danmu"
    const val DanmuDownload = "tool_danmu_download"
    const val LocalDanmu = "tool_local_danmu"
    const val RequestRecords = "tool_request_records"
    const val Config = "tool_config"
    const val DeviceAccess = "tool_device_access"
    const val CacheManagement = "tool_cache_management"
    const val Diagnostics = "tool_diagnostics"
    const val SourceProbe = "tool_source_probe"
    const val Tunnel = "tool_tunnel"
    const val TunnelSettings = "tool_tunnel_settings"
}

object CoreRoute {
    const val PullRequestLab = "core_pr_lab/{variant}"

    fun pullRequestLab(variantKey: String): String = "core_pr_lab/$variantKey"
}

object SettingsRoute {
    const val RuntimeAndDir = "settings_runtime_dir"
    const val CompatMode = "settings_compat_mode"
    const val ThemeDisplay = "settings_theme_display"
    const val WorkDir = "settings_work_dir"
    const val ServiceConfig = "settings_service_config"
    const val DanmuDownload = "settings_danmu_download"
    const val DownloadUpdate = "settings_download_update"
    const val VideoShellInjection = "settings_video_shell_injection"
    const val PlayerOverlay = "settings_player_overlay"
    const val Network = "settings_network"
    const val Proxy = "settings_proxy"
    const val GithubToken = "settings_github_token"
    const val BackupRestore = "settings_backup_restore"
    const val AdminMode = "settings_admin_mode"
    const val About = "settings_about"
}
