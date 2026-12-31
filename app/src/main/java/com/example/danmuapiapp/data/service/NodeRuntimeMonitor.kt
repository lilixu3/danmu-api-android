package com.example.danmuapiapp.data.service

import android.content.Context
import android.content.Intent
import android.os.Process
import com.example.danmuapiapp.data.util.RuntimeApiUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL

internal enum class LocalPing { Active, Idle, Timeout, Unreachable, Unknown }

internal fun nextProbeDelayMs(interactive: Boolean, active: Boolean): Long = when {
    !interactive -> 900_000L
    active -> 90_000L
    else -> 600_000L
}

/** 在 :node 的独立 IO 线程探测 JS 事件循环。拒绝连接、旧版核心和其他 HTTP 服务均不算卡死。 */
internal class NodeRuntimeMonitor(
    private val app: Context,
    private val scope: CoroutineScope,
    private val currentPort: () -> Int
) {
    private var checking: Job? = null
    private var verifiedPort = 0
    @Synchronized fun checkNow(): Job {
        checking?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            val pid = Process.myPid()
            val port = currentPort()
            if (port !in 1..65535) return@launch
            repeat(3) { attempt ->
                if (!isActive || !NodeKeepAlivePrefs.isDesiredRunning(app) || NodeKeepAlivePrefs.usesIndependentRuntime(app)) return@launch
                when (ping(port, pid)) {
                    LocalPing.Active, LocalPing.Idle -> {
                        verifiedPort = port
                        return@launch
                    }
                    LocalPing.Unknown, LocalPing.Unreachable -> {
                        verifiedPort = 0
                        return@launch
                    }
                    LocalPing.Timeout -> if (verifiedPort != port) return@launch
                }
                if (attempt < 2) delay(5_000L)
            }
            val started = NodeService.readProcessStartedElapsedMs(pid) ?: return@launch
            if (isActive && port == currentPort() && NodeKeepAlivePrefs.isDesiredRunning(app)) {
                app.sendBroadcast(Intent(app, NodeRecoveryReceiver::class.java)
                    .putExtra("pid", pid).putExtra("port", port).putExtra("started", started))
            }
        }.also { checking = it }
    }

    companion object {
        fun ping(port: Int, pid: Int): LocalPing {
            val connection = URL(RuntimeApiUrls.local(port, path = "__ping")).openConnection(Proxy.NO_PROXY) as HttpURLConnection
            var connected = false
            return try {
                connection.connectTimeout = 800
                connection.readTimeout = 2_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Connection", "close")
                connection.connect()
                connected = true
                if (connection.responseCode != 200 || connection.contentLength !in 1..256) return LocalPing.Unknown
                val body = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                if (body.optInt("pid") != pid) LocalPing.Unknown
                else if (body.optBoolean("active")) LocalPing.Active else LocalPing.Idle
            } catch (_: java.net.ConnectException) {
                LocalPing.Unreachable
            } catch (_: SocketTimeoutException) {
                if (connected) LocalPing.Timeout else LocalPing.Unknown
            } catch (_: Exception) {
                LocalPing.Unknown
            } finally {
                connection.disconnect()
            }
        }
    }
}
