package com.example.danmuapiapp.data.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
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

/** 启停由 RuntimeRepository 串行化。界面退到后台或客户端死亡时不解绑。 */
internal object ShizukuRuntime : ServiceConnection {
    @Volatile private var connecting: CompletableDeferred<IBinder>? = null
    private fun args(context: Context) = Shizuku.UserServiceArgs(
        ComponentName(context, ShizukuRuntimeService::class.java)
    ).tag("danmu.runtime").processNameSuffix("danmu_runtime")
        .daemon(true).version(BuildConfig.VERSION_CODE)

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        connecting?.complete(service)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        connecting?.completeExceptionally(IllegalStateException("Shizuku 独立服务已断开"))
    }

    private suspend fun bind(context: Context): IBinder = withContext(Dispatchers.Main.immediate) {
        val pending = CompletableDeferred<IBinder>()
        connecting = pending
        try {
            Shizuku.bindUserService(args(context), ShizukuRuntime)
            withTimeoutOrNull(15_000L) { pending.await() } ?: error("连接 Shizuku 独立服务超时")
        } finally {
            connecting = null
        }
    }

    fun stop(context: Context) {
        check(ShizukuAccess.granted()) { "请先启动 Shizuku 并授予权限" }
        Shizuku.unbindUserService(args(context), this, true)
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
        val remote = bind(context)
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
