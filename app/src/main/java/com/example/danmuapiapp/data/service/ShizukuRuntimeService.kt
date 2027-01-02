package com.example.danmuapiapp.data.service

import android.app.PendingIntent
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.annotation.Keep
import com.example.danmuapiapp.BuildConfig
import java.io.DataInputStream
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Shizuku UserService 不依赖应用进程。只有显式停止、Shizuku 退出或启动失败才会结束。 */
@Keep
class ShizukuRuntimeService @JvmOverloads constructor(
    private val context: Context? = null
) : Binder() {
    companion object {
        const val DESCRIPTOR = "danmu.node.runtime"
        const val START = IBinder.FIRST_CALL_TRANSACTION
        internal const val DESTROY = 16777115 // Shizuku UserService 标准销毁事务
    }

    private val handler = Handler(Looper.getMainLooper())
    private val retire = Runnable {
        synchronized(this) {
            if (!started || stopping) exitProcess(0)
        }
    }
    private var started = false
    @Volatile private var stopping = false
    @Volatile private var child: Process? = null

    init {
        handler.postDelayed(retire, 60_000L)
    }

    @Synchronized
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == DESTROY) {
            stopping = true
            child?.let { current ->
                // Binder 不等待子进程排空输出流，防止手动停止阻塞管理器。
                thread(name = "danmu-stop") { terminate(current) }
            }
            handler.postDelayed(retire, if (started) 5000L else 0L)
            reply?.writeNoException()
            return true
        }
        if (code != START) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(DESCRIPTOR)
        val proof = PendingIntent.CREATOR.createFromParcel(data)
        check(proof.creatorUid == getCallingUid() && proof.creatorPackage == BuildConfig.APPLICATION_ID)
        check(!stopping) { "旧服务正在退出，请稍后再试" }
        val apk = requireNotNull(data.readString())
        val libs = requireNotNull(data.readString())
        val home = File(requireNotNull(data.readString()))
        val identity = requireNotNull(data.readString())
        val port = data.readInt()
        val pipe = ParcelFileDescriptor.CREATOR.createFromParcel(data)
        if (started) {
            pipe.close()
            reply?.writeNoException()
            reply?.writeInt(0)
            return true
        }
        try {
            require(port in 1024..65535)
            val appDir = requireNotNull(File(apk).parentFile)
            require(appDir.name.startsWith(BuildConfig.APPLICATION_ID + "-") && File(apk).name == "base.apk")
            require(File(libs).parentFile == File(appDir, "lib"))
            val userId = getCallingUid() / 100000
            val files = "/storage/emulated/$userId/Android/data/${BuildConfig.APPLICATION_ID}/files"
            require(home.path == "$files/shizuku/nodejs-project")
            check(File(home, "config/.env").canRead() && home.canWrite()) {
                "Shizuku 无法访问应用专属目录，请检查系统存储限制"
            }
            started = true
            handler.removeCallbacks(retire)
            thread(name = "danmu-supervisor") {
                val work = File("/data/local/tmp/danmu-${UUID.randomUUID()}")
                var created = false
                try {
                    Os.mkdir(work.path, 448) // 0700
                    created = true
                    val project = File(work, "nodejs-project")
                    ParcelFileDescriptor.AutoCloseInputStream(pipe).use {
                        unpackRuntime(DataInputStream(it.buffered(65536)), project)
                    }
                    observeNetwork(home)
                    supervise(project, home, apk, libs, identity, port)
                } catch (e: Exception) {
                    Log.e("DanmuRuntime", "独立服务启动失败", e)
                } finally {
                    pipe.close()
                    child?.destroy()
                    if (created) work.deleteRecursively()
                    exitProcess(0)
                }
            }
        } catch (e: Exception) {
            pipe.close()
            throw e
        }
        reply?.writeNoException()
        reply?.writeInt(1)
        return true
    }

    // Shizuku v13 起可提供 Context，部分系统不允许 shell 注册网络回调。
    private fun observeNetwork(home: File) {
        val signal = Runnable {
            if (!stopping) runCatching {
                File(home, "outbound/network.changed").writeText(SystemClock.elapsedRealtime().toString())
            }
        }
        runCatching {
            val connectivity = context?.getSystemService(ConnectivityManager::class.java) ?: return
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = changed()
                override fun onLost(network: Network) = changed()
                private fun changed() {
                    handler.removeCallbacks(signal)
                    handler.postDelayed(signal, 500L)
                }
            })
        }
    }

    private fun supervise(project: File, home: File, apk: String, libs: String, identity: String, port: Int) {
        val binary = if ("64" in File(libs).name) "app_process64" else "app_process32"
        val command = ProcessBuilder(
            "/system/bin/$binary", "-Djava.library.path=$libs",
            "/system/bin", "--nice-name=danmu_shizuku_node",
            RootNodeEntry::class.java.name, "--entry", File(project, "main.js").path, "--supervised"
        ).directory(home).redirectErrorStream(true)
        command.environment().apply {
            put("CLASSPATH", apk)
            put("DANMU_SUPERVISOR_PID", android.os.Process.myPid().toString())
            put("LD_LIBRARY_PATH", libs)
            put("DANMUAPI_LIBDIR", libs)
            put("DANMU_API_HOME", home.path)
            put("DANMU_API_RUNTIME_IDENTITY", identity)
            put("DANMU_APP_OUTBOUND_CONFIG", File(home, "outbound/settings.json").path)
        }
        var retries = 0
        val pidFile = File(project.parentFile, "root_node.pid")
        while (!stopping) {
            val since = SystemClock.elapsedRealtime()
            val process = synchronized(this) {
                if (stopping) return
                pidFile.delete()
                command.start().also { child = it }
            }
            val monitor = thread(isDaemon = true, name = "danmu-health") {
                try {
                    monitor(process, pidFile, port)
                } catch (_: InterruptedException) {
                    // 服务已停止，取消等待。
                }
            }
            try {
                // 持续消费子进程输出以免管道阻塞，运行日志由 Node 自己管理。
                process.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (input.read(buffer) >= 0) { /* drain */ }
                }
            } catch (_: java.io.IOException) {
                // destroy 会关闭管道。
            }
            process.waitFor()
            child = null
            monitor.interrupt()
            val lived = SystemClock.elapsedRealtime() - since
            if (stopping || lived < 15_000L) return
            if (lived >= 1_800_000L) retries = 0
            if (++retries > 3) return
            Thread.sleep(1500L shl (retries - 1))
        }
    }

    private fun terminate(process: Process) {
        // 只操作本服务创建的 Process，避免按端口或过期 PID 误停其他服务。
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            handler.postDelayed({
                if (child === process && process.isAlive) process.destroyForcibly()
            }, 3000L)
        }
        process.destroy()
    }

    private fun monitor(process: Process, pidFile: File, port: Int) {
        Thread.sleep(15_000L)
        val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull() ?: return
        val power = runCatching { context?.getSystemService(PowerManager::class.java) }.getOrNull()
        var verified = false
        var misses = 0
        while (!stopping && child === process) {
            val ping = NodeRuntimeMonitor.ping(port, pid)
            when (ping) {
                LocalPing.Active, LocalPing.Idle -> { verified = true; misses = 0 }
                LocalPing.Unknown -> { verified = false; misses = 0 }
                LocalPing.Timeout, LocalPing.Unreachable -> if (verified && ++misses >= 3) {
                    if (!stopping && child === process) terminate(process)
                    return
                }
            }
            // Thread.sleep 不持有唤醒锁，在系统休眠期间不会定时唤醒设备。
            val interactive = runCatching { power?.isInteractive ?: true }.getOrDefault(true)
            Thread.sleep(if (misses > 0) 5_000L else nextProbeDelayMs(interactive, ping == LocalPing.Active))
        }
    }
}

internal fun unpackRuntime(input: DataInputStream, project: File) {
    val buffer = ByteArray(65536)
    while (true) {
        val path = input.readUTF()
        if (path.isEmpty()) break
        val target = File(project, normalizeRuntimeAssetPath(path))
        val bytes = input.readLong()
        require(bytes >= 0L)
        target.parentFile?.mkdirs()
        check(target.createNewFile()) { "重复的运行文件" }
        target.outputStream().use { output ->
            var remaining = bytes
            while (remaining > 0L) {
                val count = minOf(remaining, buffer.size.toLong()).toInt()
                input.readFully(buffer, 0, count)
                output.write(buffer, 0, count)
                remaining -= count
            }
        }
    }
    check(File(project, "main.js").isFile) { "缺少运行入口" }
}
