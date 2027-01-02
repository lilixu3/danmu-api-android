package com.example.danmuapiapp.data.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.example.danmuapiapp.BuildConfig
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.domain.model.RuntimeState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.DataOutputStream
import java.io.File

internal suspend fun <T : Any> stopShizukuService(
    remove: () -> Unit,
    peek: suspend () -> T?,
    destroy: suspend (T) -> Unit
) {
    try {
        remove()
        return
    } catch (e: IllegalArgumentException) {
        // SDK 在 remove=true 时传空连接，Stellar 会拒绝这个参数。
        if (e.message != "conn or args is null") throw e
    }
    // 划掉应用后仍能找到原服务。服务已退出时交给上层确认端口，不能为停止而新建服务。
    val existing = peek() ?: return
    destroy(existing)
}

/** 启停由 RuntimeRepository 串行化。界面退到后台或客户端死亡时不解绑。 */
internal object ShizukuRuntime : ServiceConnection {
    @Volatile private var connecting: CompletableDeferred<IBinder>? = null
    @Volatile private var disconnecting: CompletableDeferred<Unit>? = null
    private fun args(context: Context) = Shizuku.UserServiceArgs(
        ComponentName(context, ShizukuRuntimeService::class.java)
    ).tag("danmu.runtime").processNameSuffix("danmu_runtime")
        .daemon(true).version(BuildConfig.VERSION_CODE)

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        connecting?.complete(service)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        connecting?.completeExceptionally(IllegalStateException("Shizuku 独立服务已断开"))
        disconnecting?.complete(Unit)
    }

    private suspend fun connect(context: Context, existingOnly: Boolean): IBinder? = withContext(Dispatchers.Main.immediate) {
        val pending = CompletableDeferred<IBinder>()
        connecting = pending
        try {
            if (existingOnly) {
                // Stellar 返回 0 也表示已连接。
                if (Shizuku.peekUserService(args(context), ShizukuRuntime) < 0) return@withContext null
            } else {
                Shizuku.bindUserService(args(context), ShizukuRuntime)
            }
            val timeout = if (existingOnly) 3_000L else 15_000L
            withTimeoutOrNull(timeout) { pending.await() } ?: error("连接 Shizuku 独立服务超时")
        } finally {
            connecting = null
        }
    }

    suspend fun stop(context: Context) {
        check(ShizukuAccess.granted()) { "请先启动 Shizuku 并授予权限" }
        stopShizukuService(
            remove = { Shizuku.unbindUserService(args(context), this, true) },
            peek = { connect(context, existingOnly = true) },
            destroy = ::destroyExisting
        )
    }

    private suspend fun destroyExisting(remote: IBinder) {
        val exited = CompletableDeferred<Unit>()
        disconnecting = exited
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                check(remote.transact(ShizukuRuntimeService.DESTROY, data, reply, 0)) {
                    "独立服务未接受停止请求"
                }
                reply.readException()
            } catch (_: DeadObjectException) {
                // 服务可能在发回响应前已经退出。
                return
            } finally {
                reply.recycle()
                data.recycle()
            }
            // 等待旧服务断开，避免立即重启时连回正在退出的实例。
            check(withTimeoutOrNull(6_000L) { exited.await() } != null || !remote.isBinderAlive) {
                "等待 Shizuku 独立服务断开超时"
            }
        } finally {
            disconnecting = null
        }
    }

    fun prepareData(context: Context, variant: String): File {
        val home = RuntimePaths.projectDir(context, RunMode.Shizuku)
        val env = File(home, "config/.env")
        val source = File(RuntimePaths.normalProjectDir(context), "config/.env")
        if (!env.exists() && source.isFile) {
            env.parentFile?.mkdirs()
            source.copyTo(env)
        }
        NodeProjectManager.writeRuntimeEnv(context, home, variant, shizuku = true)
        return home
    }

    suspend fun start(context: Context, state: RuntimeState): IBinder {
        check(ShizukuAccess.granted()) { "请先启动 Shizuku 并授予权限" }
        val project = NodeProjectManager.ensureProjectExtracted(context)
        val core = "danmu_api_${state.variant.key}"
        check(NodeProjectManager.hasValidCore(File(project, core))) { "请先安装所选核心" }
        val home = prepareData(context, state.variant.key)
        AppOutboundSettingsStore.ensureConfig(context)
        AppOutboundSettingsStore.syncShizukuConfig(context)
        val identity = RuntimeIdentityStore.ensureInstanceId(context)
        val proof = PendingIntent.getBroadcast(
            context, 6513, Intent(context, NodeRecoveryReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val remote = checkNotNull(connect(context, existingOnly = false))
        val pipe = ParcelFileDescriptor.createPipe()
        pipe[1].use { writer ->
            pipe[0].use { reader ->
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(ShizukuRuntimeService.DESCRIPTOR)
                    proof.writeToParcel(data, 0)
                    data.writeString(context.applicationInfo.sourceDir)
                    data.writeString(context.applicationInfo.nativeLibraryDir)
                    data.writeString(home.absolutePath)
                    data.writeString(identity)
                    data.writeInt(state.port)
                    reader.writeToParcel(data, 0)
                    check(remote.transact(ShizukuRuntimeService.START, data, reply, 0))
                    reply.readException()
                    if (reply.readInt() == 0) return remote
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }
            // 通过单向管道提供运行文件，避免 shell 读取应用私有目录或执行共享存储中的脚本。
            val excluded = setOf(".git", ".cache", "logs")
            val roots = AppRuntimeAssets.names(context) + listOf("node_modules", core)
            DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(writer).buffered(65536)).use { out ->
                val buffer = ByteArray(65536)
                for (root in roots) {
                    val files = File(project, root).walkTopDown().onEnter {
                        it.name !in excluded &&
                            !OsConstants.S_ISLNK(Os.lstat(it.path).st_mode)
                    }
                    for (file in files) {
                        if (!file.isFile || file.name == ".env" ||
                            !OsConstants.S_ISREG(Os.lstat(file.path).st_mode)) continue
                        out.writeUTF(file.relativeTo(project).path)
                        val length = file.length()
                        out.writeLong(length)
                        file.inputStream().use { input ->
                            var remaining = length
                            while (remaining > 0) {
                                val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                                check(count > 0) { "核心文件在传输期间发生变化" }
                                out.write(buffer, 0, count)
                                remaining -= count
                            }
                        }
                    }
                }
                out.writeUTF("")
            }
        }
        return remote
    }
}
