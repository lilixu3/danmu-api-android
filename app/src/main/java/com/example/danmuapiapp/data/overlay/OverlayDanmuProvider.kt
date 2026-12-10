package com.example.danmuapiapp.data.overlay

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig
import com.example.danmuapiapp.data.service.VideoShellXposedServiceRegistry
import com.example.danmuapiapp.domain.model.RunMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class OverlayDanmuProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        return OverlayDanmuRequestHandler.call(
            requireNotNull(context).applicationContext,
            Binder.getCallingUid(),
            method,
            extras
        )
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

internal object OverlayDanmuRequestHandler {
    fun call(context: Context, callingUid: Int, method: String, extras: Bundle?): Bundle = try {
        val caller = authorizedCaller(context, callingUid)
        when (method) {
            "search" -> response("result" to runBlocking(Dispatchers.IO) {
                OverlayCommentApi.search(context, extras?.getString("keyword").orEmpty())
            })
            "episodes" -> response("result" to runBlocking(Dispatchers.IO) {
                OverlayCommentApi.episodes(context, extras?.getLong("anime_id") ?: 0L)
            })
            "load" -> load(context, caller, extras)
            "comments" -> comments(caller, extras)
            else -> error("未知的弹幕请求")
        }
    } catch (error: Throwable) {
        Log.w("PlayerOverlay", "弹幕桥接请求失败 method=$method uid=$callingUid", error)
        Bundle().apply { putString("error", error.message ?: "弹幕请求失败") }
    }

    private fun load(context: Context, caller: String, extras: Bundle?): Bundle {
        val choice = extras?.let { values ->
            val id = values.getLong("episode_id", 0L)
            if (id > 0L) OverlayChoice(id, values.getString("episode_label").orEmpty()) else null
        }
        val episode = runBlocking(Dispatchers.IO) {
            OverlayCommentApi.load(context, extras?.getString("title").orEmpty(), choice)
        }
        trimExpiredResults()
        val id = UUID.randomUUID().toString()
        results[id] = CachedEpisode(caller, episode, System.currentTimeMillis() + CACHE_TTL_MS)
        return Bundle().apply {
            putString("load_id", id)
            putString("label", episode.label)
            putInt("count", episode.comments.size)
        }
    }

    private fun comments(caller: String, extras: Bundle?): Bundle {
        val id = extras?.getString("load_id") ?: error("弹幕结果已失效")
        val entry = results[id]?.takeIf { it.owner == caller && it.expiresAt > System.currentTimeMillis() }
            ?: error("弹幕结果已失效，请重新加载")
        val start = extras.getInt("offset").coerceIn(0, entry.episode.comments.size)
        val end = (start + extras.getInt("limit", 500).coerceIn(1, 500))
            .coerceAtMost(entry.episode.comments.size)
        val items = ArrayList<Bundle>(end - start)
        for (index in start until end) {
            val comment = entry.episode.comments[index]
            items += Bundle().apply {
                putLong("time_ms", comment.timeMs)
                putInt("mode", comment.mode)
                putInt("color", comment.color)
                putString("text", comment.text)
            }
        }
        return Bundle().apply { putParcelableArrayList("items", items) }
    }

    private fun authorizedCaller(context: Context, callingUid: Int): String {
        check(RuntimeModePrefs.get(context) == RunMode.Root) { "播放器悬浮弹幕仅在 Root 模式开放" }
        check(OverlayPreferences.isLsposedEnabled(context)) { "播放器悬浮弹幕已关闭" }
        val packages = context.packageManager.getPackagesForUid(callingUid)?.toSet().orEmpty()
        check(packages.isNotEmpty()) { "无法确认播放器身份" }
        val service = VideoShellXposedServiceRegistry.currentService()
            ?: error("LSPosed Service 未连接")
        val scopedPlayers = runCatching { service.scope.toSet() }.getOrDefault(emptySet()) -
            VideoShellInjectionRemoteConfig.NATIVE_HOST_PACKAGES - context.packageName
        return packages.firstOrNull { it == FILMLY && it in scopedPlayers }
            ?: error("请求应用不在 LSPosed 播放器作用域中")
    }

    private fun trimExpiredResults() {
        val now = System.currentTimeMillis()
        results.entries.removeIf { it.value.expiresAt <= now }
        if (results.size >= MAX_CACHED_RESULTS) {
            results.entries.minByOrNull { it.value.expiresAt }?.let { results.remove(it.key, it.value) }
        }
    }

    private fun response(vararg values: Pair<String, String>) = Bundle().apply {
        values.forEach { (key, value) -> putString(key, value) }
    }

    private data class CachedEpisode(val owner: String, val episode: OverlayEpisode, val expiresAt: Long)

    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val MAX_CACHED_RESULTS = 4
    private val results = ConcurrentHashMap<String, CachedEpisode>()
}
