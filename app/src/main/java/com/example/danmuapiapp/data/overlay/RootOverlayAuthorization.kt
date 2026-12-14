package com.example.danmuapiapp.data.overlay

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import com.example.danmuapiapp.data.service.RootShell
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.domain.model.RunMode

internal object RootOverlayAuthorization {
    data class Result(
        val permissions: OverlayPermissions,
        val message: String,
        val rootGranted: Boolean = false
    ) {
        val ready: Boolean get() = rootGranted && permissions.ready
    }

    fun grant(context: Context): Result {
        val appContext = context.applicationContext
        if (RuntimeModePrefs.get(appContext) != RunMode.Root) {
            return Result(OverlayPermissions.read(appContext), "请先切换到 Root 模式")
        }
        if (!RootShell.hasRoot()) {
            return Result(OverlayPermissions.read(appContext), "未获得 Root 授权，请在 Root 管理器中允许本应用")
        }

        val current = OverlayPermissions.read(appContext)
        if (current.ready) return Result(current, "Root 已授权", rootGranted = true)
        val packageName = shellQuote(appContext.packageName)
        val component = ComponentName(appContext, PlayerOverlayService::class.java)
        val flattenedComponent = shellQuote(component.flattenToString())
        val failures = mutableListOf<String>()

        if (!current.window && !setAppOp(packageName, "SYSTEM_ALERT_WINDOW")) {
            failures += "显示在其他应用上层"
        }
        if (!current.usage && !setAppOp(packageName, "GET_USAGE_STATS")) {
            failures += "使用情况访问"
        }
        if (!current.notifications && !allowNotificationListener(flattenedComponent)) {
            failures += "通知使用权"
        }

        var permissions = OverlayPermissions.read(appContext)
        var attempts = 0
        while (!permissions.ready && attempts < 5) {
            Thread.sleep(150)
            permissions = OverlayPermissions.read(appContext)
            attempts++
        }

        if (permissions.notifications) {
            runCatching { NotificationListenerService.requestRebind(component) }
        }
        if (permissions.ready) {
            return Result(permissions, "Root 已配置通知、使用情况访问和悬浮窗权限", rootGranted = true)
        }

        val missing = permissions.missing.joinToString("、") { it.label }
        val commandDetails = failures.takeIf { it.isNotEmpty() }?.joinToString("、")
        val message = buildString {
            append("Root 配置未完成，仍缺少：").append(missing)
            if (commandDetails != null) append("。系统命令未能设置：").append(commandDetails)
        }
        return Result(permissions, message, rootGranted = true)
    }

    private fun setAppOp(packageName: String, operation: String): Boolean {
        val commands = listOf(
            "cmd appops set --user current $packageName $operation allow",
            "cmd appops set $packageName $operation allow",
            "appops set --user current $packageName $operation allow",
            "appops set $packageName $operation allow"
        )
        return runCommands(commands)
    }

    private fun allowNotificationListener(component: String): Boolean = runCommands(
        listOf(
            "cmd notification allow_listener $component"
        )
    )

    private fun runCommands(commands: List<String>): Boolean {
        for (command in commands) {
            if (runCatching { RootShell.exec(command).ok }.getOrDefault(false)) return true
        }
        return false
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"
}
