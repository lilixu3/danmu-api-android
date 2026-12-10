package com.example.danmuapiapp.data.overlay

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.example.danmuapiapp.BuildConfig
import com.example.danmuapiapp.data.repository.DanmuFilePreviewParser
import com.example.danmuapiapp.data.repository.buildDanmuCommentUrl
import com.example.danmuapiapp.data.repository.useCancellableResponse
import com.example.danmuapiapp.data.util.RuntimeApiAccess
import com.example.danmuapiapp.data.util.RuntimeApiAccessResolver
import com.example.danmuapiapp.data.util.applyRuntimeApiAuth
import com.example.danmuapiapp.domain.model.DanmuDownloadFormat
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal data class OverlayComment(val timeMs: Long, val mode: Int, val color: Int, val text: String)
internal data class OverlayEpisode(val label: String, val comments: List<OverlayComment>)

internal data class OverlayChoice(val id: Long, val label: String)

internal object OverlayCommentApi {
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build()

    private fun access(context: Context) = RuntimeApiAccessResolver.resolve(
        context, context.getSharedPreferences("runtime", Context.MODE_PRIVATE), 9321
    )

    private fun base(access: RuntimeApiAccess) = "http://127.0.0.1:${access.port}".toHttpUrl().newBuilder().apply {
        if (access.runtimeToken.isNotBlank()) addPathSegment(access.runtimeToken)
    }.build().toString().trimEnd('/')

    suspend fun search(context: Context, keyword: String) = access(context).let { access ->
        val url = "${base(access)}/api/v2/search/anime".toHttpUrl().newBuilder().addQueryParameter("keyword", keyword.trim()).build()
        val request = Request.Builder().url(url).applyRuntimeApiAuth(access).build()
        client.newCall(request).useCancellableResponse {
            check(it.isSuccessful) { "搜索失败（HTTP ${it.code}）" }
            it.body.string()
        }
    }

    suspend fun episodes(context: Context, animeId: Long) = access(context).let { access ->
        val request = Request.Builder().url("${base(access)}/api/v2/bangumi/$animeId").applyRuntimeApiAuth(access).build()
        client.newCall(request).useCancellableResponse {
            check(it.isSuccessful) { "读取分集失败（HTTP ${it.code}）" }
            it.body.string()
        }
    }

    suspend fun load(context: Context, title: String, choice: OverlayChoice? = null): OverlayEpisode {
        val access = access(context)
        return if (choice != null) loadEpisode(access, choice) else load(access, title)
    }

    internal suspend fun load(access: RuntimeApiAccess, title: String): OverlayEpisode {
        val base = base(access)
        val body = JSONObject().put("fileName", title).toString().toRequestBody("application/json".toMediaType())
        val matchRequest = Request.Builder().url("$base/api/v2/match").applyRuntimeApiAuth(access).post(body).build()
        val match = client.newCall(matchRequest).useCancellableResponse { response ->
            check(response.isSuccessful) { "剧集匹配失败（HTTP ${response.code}）" }
            val result = JSONObject(response.body.string())
            val first = result.optJSONArray("matches")?.optJSONObject(0)
            check(result.optBoolean("isMatched", first != null) && first != null) { "未匹配到剧集，可手动搜索选择分集" }
            first
        }
        val id = match.optLong("episodeId")
        check(id > 0) { "匹配结果缺少剧集 ID" }
        val label = listOf(match.optString("animeTitle"), match.optString("episodeTitle")).filter { it.isNotBlank() }.joinToString(" · ")
        return loadEpisode(access, OverlayChoice(id, label.ifBlank { title }))
    }

    internal suspend fun loadEpisode(access: RuntimeApiAccess, chosen: OverlayChoice): OverlayEpisode {
        val url = buildDanmuCommentUrl(base(access), DanmuDownloadFormat.Json, chosen.id, "")
        val request = Request.Builder().url(url).applyRuntimeApiAuth(access).build()
        return client.newCall(request).useCancellableResponse { response ->
            check(response.isSuccessful) { "读取弹幕失败（HTTP ${response.code}）" }
            val prefix = response.peekBody(256).string().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            val format = when {
                prefix.startsWith("<") -> DanmuDownloadFormat.Xml
                prefix.startsWith("{") || prefix.startsWith("[") -> DanmuDownloadFormat.Json
                else -> error("弹幕响应格式错误")
            }
            val file = try {
                DanmuFilePreviewParser.parse(response.body.byteStream(), format, "", "",
                    response.body.contentLength(), previewLimit = 100_000)
            } catch (e: JSONException) {
                throw IllegalStateException("弹幕 JSON 格式错误", e)
            }
            check(file.parseError == null) { "弹幕 ${format.label} 格式错误" }
            val comments = file.items.mapNotNull {
                val time = it.timeSeconds ?: return@mapNotNull null
                if (!time.isFinite() || time < 0) return@mapNotNull null
                val text = it.text.filterNot { char -> char < ' ' && char !in "\t\r\n" }
                if (text.isBlank()) return@mapNotNull null
                OverlayComment((time * 1000).toLong(), it.mode.toIntOrNull() ?: 1,
                    (it.color.toIntOrNull() ?: 0xffffff) or 0xff000000.toInt(), text)
            }.sortedBy { it.timeMs }
            OverlayEpisode(chosen.label, comments)
        }
    }
}

internal object OverlayComments {
    private fun call(context: Context, method: String, extras: Bundle = Bundle()): Bundle {
        val uri = Uri.parse("content://${BuildConfig.APPLICATION_ID}.overlay-api")
        val result = context.contentResolver.call(uri, method, null, extras)
            ?: error("弹幕服务没有响应")
        result.getString("error")?.let { error(it) }
        return result
    }

    suspend fun search(context: Context, keyword: String): String = withContext(Dispatchers.IO) {
        call(context, "search", Bundle().apply { putString("keyword", keyword) })
            .getString("result").orEmpty()
    }

    suspend fun episodes(context: Context, animeId: Long): String = withContext(Dispatchers.IO) {
        call(context, "episodes", Bundle().apply { putLong("anime_id", animeId) })
            .getString("result").orEmpty()
    }

    suspend fun load(context: Context, title: String, choice: OverlayChoice? = null): OverlayEpisode = withContext(Dispatchers.IO) {
        val response = call(context, "load", Bundle().apply {
            putString("title", title)
            choice?.let {
                putLong("episode_id", it.id)
                putString("episode_label", it.label)
            }
        })
        val id = response.getString("load_id") ?: error("弹幕读取结果已失效")
        val count = response.getInt("count").coerceIn(0, 100_000)
        val comments = ArrayList<OverlayComment>(count)
        var offset = 0
        while (offset < count) {
            coroutineContext.ensureActive()
            val chunk = call(context, "comments", Bundle().apply {
                putString("load_id", id)
                putInt("offset", offset)
                putInt("limit", 500)
            })
            @Suppress("DEPRECATION")
            val items = chunk.getParcelableArrayList<Bundle>("items").orEmpty()
            items.forEach { item ->
                comments += OverlayComment(
                    item.getLong("time_ms"), item.getInt("mode"), item.getInt("color"), item.getString("text").orEmpty()
                )
            }
            if (items.isEmpty()) break
            offset += items.size
        }
        OverlayEpisode(response.getString("label").orEmpty(), comments)
    }

    internal suspend fun load(access: RuntimeApiAccess, title: String): OverlayEpisode =
        OverlayCommentApi.load(access, title)

    internal suspend fun loadEpisode(access: RuntimeApiAccess, choice: OverlayChoice): OverlayEpisode =
        OverlayCommentApi.loadEpisode(access, choice)
}
