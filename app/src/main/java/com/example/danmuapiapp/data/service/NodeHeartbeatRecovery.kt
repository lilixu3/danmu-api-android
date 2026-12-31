package com.example.danmuapiapp.data.service

import android.content.Context
import android.content.Intent
import java.util.concurrent.locks.ReentrantLock
import com.example.danmuapiapp.data.util.PortProbe

internal enum class HeartbeatRecoveryAction { None, PortOccupied, ReattachHost, RecoverRuntime }

internal fun heartbeatRecoveryAction(
    desiredRunning: Boolean,
    isRootMode: Boolean,
    portOpen: Boolean,
    nodeProcessRunning: Boolean,
    foregroundHostRunning: Boolean
): HeartbeatRecoveryAction = when {
    !desiredRunning || isRootMode -> HeartbeatRecoveryAction.None
    portOpen && !nodeProcessRunning -> HeartbeatRecoveryAction.PortOccupied
    portOpen && !foregroundHostRunning -> HeartbeatRecoveryAction.ReattachHost
    portOpen -> HeartbeatRecoveryAction.None
    else -> HeartbeatRecoveryAction.RecoverRuntime
}

/** 主进程串行处理心跳、守护退出和已确认的本地卡死事件。 */
internal object NodeHeartbeatRecovery {
    private val recoveryLock = ReentrantLock()

    fun tick(
        context: Context, source: String, pid: Int = 0, expectedPort: Int = 0,
        started: Long = -1L, canRecover: () -> Boolean
    ) {
        if (!recoveryLock.tryLock()) return
        try {
            tickLocked(context, source, pid, expectedPort, started, canRecover)
        } catch (error: Exception) {
            AppDiagnosticLogger.w(context, source, "后台恢复检查失败，将在下次心跳重试：${error.message}", error)
        } finally {
            recoveryLock.unlock()
        }
    }

    private fun tickLocked(
        context: Context, source: String, pid: Int, expectedPort: Int,
        started: Long, canRecover: () -> Boolean
    ) {
        val appContext = context.applicationContext
        if (!canRecover() || !NodeKeepAlivePrefs.isDesiredRunning(appContext) || NodeKeepAlivePrefs.usesIndependentRuntime(appContext)) return
        val port = appContext.getSharedPreferences("runtime", Context.MODE_PRIVATE).getInt("port", 9321)
        if (port !in 1..65535) return
        val portOpen = PortProbe.isOpen(port = port)
        val hung = pid > 0
        fun sameProcess() = expectedPort == port && started >= 0L &&
            NodeService.recoveryCandidatePid(appContext) == pid && NodeService.readProcessStartedElapsedMs(pid) == started
        if (hung && (!portOpen || !sameProcess() || NodeRuntimeMonitor.ping(port, pid) != LocalPing.Timeout)) return
        val action = if (hung) HeartbeatRecoveryAction.RecoverRuntime else heartbeatRecoveryAction(
            desiredRunning = canRecover() && NodeKeepAlivePrefs.isDesiredRunning(appContext),
            isRootMode = NodeKeepAlivePrefs.usesIndependentRuntime(appContext),
            portOpen = portOpen,
            nodeProcessRunning = portOpen && NodeService.isProcessRunning(appContext),
            foregroundHostRunning = !portOpen || NodeService.isForegroundHostRunning(appContext)
        )
        when (action) {
            HeartbeatRecoveryAction.None -> {
                if (portOpen && canRecover()) appContext.sendBroadcast(
                    Intent(NodeService.probeAction).setPackage(appContext.packageName)
                )
                return
            }
            HeartbeatRecoveryAction.PortOccupied -> {
                AppDiagnosticLogger.w(appContext, source, "恢复跳过：端口 $port 已占用，未发现本应用 Node 进程")
                return
            }
            HeartbeatRecoveryAction.ReattachHost -> {
                NodeService.ensureForegroundNotification(appContext)
                return
            }
            HeartbeatRecoveryAction.RecoverRuntime -> Unit
        }
        val projectDir = RuntimePaths.normalProjectDir(appContext)
        if (!NodeProjectManager.hasSelectedCoreInstalled(appContext, projectDir)) return
        try {
            if (!canRecover() || !NodeKeepAlivePrefs.isDesiredRunning(appContext)) return
            if (!NodeRecoveryHistory.claim(appContext)) return
            NodeProjectManager.syncRuntimeEnvIfProjectReady(appContext, projectDir)
            if (!canRecover() || !NodeKeepAlivePrefs.isDesiredRunning(appContext) || NodeKeepAlivePrefs.usesIndependentRuntime(appContext)) return
            if (hung) {
                if (!sameProcess() || !NodeService.killProcessIfRunning(appContext, pid)) return
                if (!NodeService.waitForProcessStop(appContext, port, 2_000L)) return
            } else if (!NodeService.recoverStaleProcessIfNeeded(appContext, port)) {
                AppDiagnosticLogger.w(appContext, source, "旧 Node 进程尚未退出，本轮不重复启动")
                return
            }
            if (canRecover() && NodeService.requestRecoveryStart(appContext)) {
                NodeRecoveryHistory.record(appContext, when (source) {
                    "SystemHeartbeat" -> "系统心跳检测到服务端口关闭"
                    "AccessibilityKeepAlive" -> "无障碍心跳检测到服务端口关闭"
                    else -> source
                })
                AppDiagnosticLogger.i(appContext, source, "已投递后台恢复请求，等待运行时确认")
            }
        } catch (error: Exception) {
            AppDiagnosticLogger.w(appContext, source, "后台恢复失败，将在下次心跳或返回应用时重试：${error.message}", error)
        }
    }
}
