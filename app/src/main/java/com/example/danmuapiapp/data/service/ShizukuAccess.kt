package com.example.danmuapiapp.data.service

import android.content.pm.PackageManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** 同一时间仅允许一个入口请求授权。授权结果回来之前不改变运行模式。 */
internal object ShizukuAccess {
    val status = MutableStateFlow("正在检查 Shizuku")
    private var requestCode = 6513
    private var pending: CompletableDeferred<Boolean>? = null

    fun initialize() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            pending?.complete(false)
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { code, result ->
            if (code == requestCode) {
                pending?.complete(result == PackageManager.PERMISSION_GRANTED)
                refresh()
            }
        }
        refresh()
    }

    fun granted(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun refresh() {
        status.value = when {
            !Shizuku.pingBinder() -> "未连接，请先启动 Shizuku"
            Shizuku.isPreV11() -> "请更新 Shizuku"
            granted() -> "已授权"
            else -> "尚未授权"
        }
    }

    suspend fun authorize(): String? = withContext(Dispatchers.Main.immediate) {
        refresh()
        if (granted()) return@withContext null
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return@withContext status.value
        if (pending != null) return@withContext "正在等待 Shizuku 授权"
        val result = CompletableDeferred<Boolean>()
        pending = result
        try {
            Shizuku.requestPermission(++requestCode)
            when (withTimeoutOrNull(60_000L) { result.await() }) {
                true -> if (granted()) null else "Shizuku 已断开，请重试"
                false -> "未获 Shizuku 授权，请在 Shizuku 中允许本应用"
                null -> "等待 Shizuku 授权超时"
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "请求 Shizuku 授权失败，请检查 Shizuku 是否正在运行"
        } finally {
            pending = null
            refresh()
        }
    }
}
