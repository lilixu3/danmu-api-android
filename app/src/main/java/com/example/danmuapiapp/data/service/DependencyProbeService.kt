package com.example.danmuapiapp.data.service

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.ResultReceiver
import com.example.danmuapiapp.NodeBridge
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** A single node::Start per private process. Never opens a port or starts the live host. */
internal class DependencyProbeService : Service() {
    @Suppress("DEPRECATION")
    override fun onBind(intent: Intent): IBinder? {
        val receiver = intent.getParcelableExtra<ResultReceiver>("result") ?: return null
        val path = intent.getStringExtra("candidate") ?: return null
        thread(name = "dependency-probe") {
            val code = runCatching {
                val core = File(path).canonicalFile
                val project = requireNotNull(core.parentFile)
                require(project == RuntimePaths.normalProjectDir(this).canonicalFile)
                require(core.name.contains(".staging-") || core.name.contains(".dependency-repair-"))
                require(listOf('*', ',').none { it in core.path })
                val source = assets.open("dependency-probe.mjs").bufferedReader().use { it.readText() }
                NodeRuntimeEnv.install(cacheDir, cacheDir)
                NodeBridge.startNodeWithArguments(arrayOf(
                    "node", "--no-addons", "--permission", "--allow-fs-read=$core",
                    "--allow-fs-read=${project.resolve("node_modules")}",
                    "--input-type=module", "-e", source, core.path
                ))
            }.getOrDefault(-1)
            receiver.send(code, null)
        }
        return Binder()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // Android may reuse a stopped service's process. A second embedded Node start is unsafe.
        Process.killProcess(Process.myPid())
        return false
    }

    companion object {
        suspend fun check(context: Context, candidate: File) {
            val result = CompletableDeferred<Int>()
            val receiver = object : ResultReceiver(null) {
                override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                    result.complete(resultCode)
                }
            }
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
                override fun onServiceDisconnected(name: ComponentName) { result.complete(-1) }
                override fun onBindingDied(name: ComponentName) { result.complete(-1) }
                override fun onNullBinding(name: ComponentName) { result.complete(-1) }
            }
            val intent = Intent(context, DependencyProbeService::class.java)
                .putExtra("candidate", candidate.canonicalPath)
                .putExtra("result", receiver)
            try {
                if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                    throw IOException("无法启动独立依赖检查进程")
                }
                val code = withTimeoutOrNull(30_000L) { result.await() }
                    ?: throw IOException("核心依赖试载超时")
                if (code != 0) throw IOException("核心依赖试载失败（$code），未切换核心")
            } finally {
                runCatching { context.unbindService(connection) }
            }
        }
    }
}
