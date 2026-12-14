package com.example.danmuapiapp.xposed

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.danmuapiapp.data.overlay.OverlayChoice
import com.example.danmuapiapp.data.overlay.OverlayComments
import com.example.danmuapiapp.data.overlay.OverlayDisplaySetting
import com.example.danmuapiapp.data.overlay.VideoClock
import com.example.danmuapiapp.data.repository.runCatchingCancellable
import com.example.danmuapiapp.domain.model.cleanDownloadAnimeTitle
import com.example.danmuapiapp.ui.component.OverlayDisplayControls
import com.example.danmuapiapp.ui.component.OverlayTuningRow
import com.example.danmuapiapp.ui.component.overlayOffsetLabel
import com.example.danmuapiapp.ui.screen.download.DownloadAnimeCandidate
import com.example.danmuapiapp.ui.screen.download.DownloadEpisodeCandidate
import com.example.danmuapiapp.ui.screen.download.parseAnimeCandidates
import com.example.danmuapiapp.ui.screen.download.parsePushEpisodeCandidates
import com.example.danmuapiapp.ui.screen.download.stripSourceTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val lightPanelColors = lightColorScheme(
    primary = Color(0xff345b98), onPrimary = Color.White,
    primaryContainer = Color(0xffe3ecff), onPrimaryContainer = Color(0xff203e72),
    surface = Color(0xfffcfdff), onSurface = Color(0xff1a2539),
    surfaceContainerLow = Color(0xfff1f4fa), surfaceContainer = Color(0xffeaf0f8),
    onSurfaceVariant = Color(0xff536077), outline = Color(0xff78869d), outlineVariant = Color(0xffd5deed)
)
private val darkPanelColors = darkColorScheme(
    primary = Color(0xffb3cdff), onPrimary = Color(0xff172d52),
    primaryContainer = Color(0xff233a61), onPrimaryContainer = Color(0xffdfebff),
    surface = Color(0xff161e2b), onSurface = Color(0xffeef3ff),
    surfaceContainerLow = Color(0xff1c2738), surfaceContainer = Color(0xff243146),
    onSurfaceVariant = Color(0xffbecadf), outline = Color(0xff8d9cb4), outlineVariant = Color(0xff3d4d67)
)

private enum class PanelPage(val title: String) {
    Home("悬浮弹幕"), Search("搜索剧集"), Episodes("选择分集"), Display("弹幕设置")
}

@Composable
internal fun OverlayPanel(
    state: OverlayPanelState,
    maxHeightDp: Int,
    close: () -> Unit,
    hide: () -> Unit,
    changeDisplay: (String, OverlayDisplaySetting, Int) -> Unit,
    resetDisplay: (String) -> Unit,
    changeOffset: (Int) -> Unit,
    changeClock: (VideoClock) -> Unit,
    match: (OverlayPanelState, OverlayChoice?) -> Boolean,
    onBackChanged: (() -> Unit) -> Unit
) {
    MaterialTheme(colorScheme = if (state.darkTheme) darkPanelColors else lightPanelColors) {
        key(state.pkg, state.query) {
            PanelContent(
                state, maxHeightDp, close, hide,
                changeDisplay = { setting, direction -> changeDisplay(state.pkg, setting, direction) },
                resetDisplay = { resetDisplay(state.pkg) },
                changeOffset = changeOffset,
                changeClock = changeClock,
                match = match,
                onBackChanged = onBackChanged
            )
        }
    }
}

@Composable
private fun PanelContent(
    state: OverlayPanelState,
    maxHeightDp: Int,
    close: () -> Unit,
    hide: () -> Unit,
    changeDisplay: (OverlayDisplaySetting, Int) -> Unit,
    resetDisplay: () -> Unit,
    changeOffset: (Int) -> Unit,
    changeClock: (VideoClock) -> Unit,
    match: (OverlayPanelState, OverlayChoice?) -> Boolean,
    onBackChanged: (() -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchScroll = rememberLazyListState()
    var page by remember { mutableStateOf(PanelPage.Home) }
    var keyword by remember { mutableStateOf(state.query?.title?.replace(Regex(""" S\d+E\d+$"""), "").orEmpty()) }
    var results by remember { mutableStateOf(emptyList<DownloadAnimeCandidate>()) }
    var series by remember { mutableStateOf<DownloadAnimeCandidate?>(null) }
    var episodes by remember { mutableStateOf(emptyList<DownloadEpisodeCandidate>()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }

    fun request(work: suspend () -> Unit) {
        job?.cancel()
        keyboard?.hide()
        focus.clearFocus()
        message = ""
        loading = true
        job = scope.launch {
            runCatchingCancellable { work() }.onFailure { message = it.message ?: "读取失败，请重试" }
            loading = false
        }
    }

    fun search() {
        val term = keyword.trim()
        if (term.isEmpty()) return
        results = emptyList()
        request {
            results = withContext(Dispatchers.IO) { parseAnimeCandidates(OverlayComments.search(context, term)) }
            searchScroll.scrollToItem(0)
            if (results.isEmpty()) message = "没找到相关剧集，试试其他剧名。"
        }
    }

    fun openEpisodes(item: DownloadAnimeCandidate) {
        series = item
        page = PanelPage.Episodes
        episodes = emptyList()
        request {
            episodes = withContext(Dispatchers.IO) { parsePushEpisodeCandidates(OverlayComments.episodes(context, item.animeId)) }
            if (episodes.isEmpty()) message = "该来源暂无分集。"
        }
    }

    fun back() {
        if (page == PanelPage.Home) {
            close()
            return
        }
        job?.cancel()
        keyboard?.hide()
        focus.clearFocus()
        loading = false
        message = ""
        page = if (page == PanelPage.Episodes) PanelPage.Search else PanelPage.Home
    }

    SideEffect { onBackChanged(::back) }

    val colors = MaterialTheme.colorScheme
    val home = page == PanelPage.Home
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(Modifier.heightIn(max = maxHeightDp.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = if (home) 16.dp else 4.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!home) IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
                Text(page.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (home) TextButton(onClick = hide) {
                    Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("本次隐藏")
                }
                IconButton(onClick = close) { Icon(Icons.Rounded.Close, "关闭面板") }
            }
            if (home) {
                PanelHome(state, changeClock, onSearch = { page = PanelPage.Search },
                    onSettings = { page = PanelPage.Display }, restore = { if (match(state, null)) close() })
            } else {
                HorizontalDivider(color = colors.outlineVariant)
                when (page) {
                    PanelPage.Search -> {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = keyword, onValueChange = { keyword = it }, modifier = Modifier.weight(1f),
                                    placeholder = { Text("输入剧名") }, singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { search() })
                                )
                                FilledIconButton(onClick = ::search, enabled = keyword.isNotBlank()) {
                                    Icon(Icons.Rounded.Search, "搜索")
                                }
                            }
                            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                            LazyColumn(state = searchScroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(results, key = { it.animeId }) { item ->
                                    val details = listOfNotNull(
                                        item.sourceLabel.takeIf { it.isNotBlank() }, item.year.takeIf { it.isNotBlank() },
                                        item.episodeCount.takeIf { it > 0 }?.let { "${it} 集" }
                                    ).joinToString(" · ")
                                    Surface(
                                        onClick = { openEpisodes(item) },
                                        shape = RoundedCornerShape(13.dp), color = colors.surfaceContainerLow
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(cleanDownloadAnimeTitle(item.title), maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onSurfaceVariant)
                                            }
                                            Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    PanelPage.Episodes -> series?.let { item ->
                        val title = cleanDownloadAnimeTitle(item.title)
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (message.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                if (episodes.isEmpty()) TextButton(onClick = { openEpisodes(item) }) { Text("重试") }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(92.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                items(episodes, key = { it.episodeId }) { episode ->
                                    EpisodeTile(episode, selected = state.choice?.id == episode.episodeId) {
                                        val choice = OverlayChoice(episode.episodeId, "$title · ${stripSourceTag(episode.title)}")
                                        if (match(state, choice)) close() else message = "播放内容已变化，请重新选择。"
                                    }
                                }
                            }
                        }
                    }
                    PanelPage.Display -> PanelTuning(state, changeDisplay, resetDisplay, changeOffset)
                    PanelPage.Home -> Unit
                }
            }
        }
    }
}

@Composable
private fun PanelHome(
    state: OverlayPanelState, changeClock: (VideoClock) -> Unit,
    onSearch: () -> Unit, onSettings: () -> Unit, restore: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(36.dp).background(colors.surface.copy(alpha = 0.6f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.Subtitles, null, Modifier.size(20.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (state.choice == null) "自动匹配" else "手动匹配", style = MaterialTheme.typography.labelMedium)
                    Text(state.info.ifBlank { "等待播放器开始播放" }, maxLines = 3,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        state.manualClock?.let { ManualProgress(it, changeClock) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelShortcut(Modifier.weight(1f), Icons.Rounded.Search, "搜索剧集", onSearch)
            PanelShortcut(Modifier.weight(1f), Icons.Rounded.Tune, "调节显示", onSettings)
        }
        if (state.choice != null) {
            TextButton(onClick = restore, modifier = Modifier.align(Alignment.End)) { Text("恢复自动匹配") }
        }
    }
}

@Composable
private fun ManualProgress(clock: VideoClock, changeClock: (VideoClock) -> Unit) {
    var time by remember(clock) { mutableLongStateOf(clock.at(SystemClock.elapsedRealtime()) / 1000) }
    var editing by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf("") }
    var seconds by remember { mutableStateOf("") }
    LaunchedEffect(clock, editing) {
        while (!editing && clock.speed > 0f) {
            time = clock.at(SystemClock.elapsedRealtime()) / 1000
            delay(250)
        }
    }
    fun shift(delta: Long) {
        val now = SystemClock.elapsedRealtime()
        changeClock(VideoClock((clock.at(now) + delta).coerceAtLeast(0), now, clock.speed))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (editing) {
            val position = manualPositionMs(minutes, seconds)
            fun applyTime() {
                if (position == null) return
                changeClock(VideoClock(position, SystemClock.elapsedRealtime(), clock.speed))
                editing = false
            }
            OutlinedTextField(minutes, { if (it.length <= 4 && it.all(Char::isDigit)) minutes = it },
                Modifier.weight(1f), singleLine = true, label = { Text("分") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(seconds, { if (it.length <= 2 && it.all(Char::isDigit)) seconds = it },
                Modifier.weight(1f), singleLine = true, label = { Text("秒") }, isError = (seconds.toIntOrNull() ?: 0) > 59,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyTime() }))
            IconButton(onClick = { editing = false }) { Icon(Icons.Rounded.Close, "取消校准") }
            IconButton(onClick = ::applyTime, enabled = position != null) { Icon(Icons.Rounded.Check, "应用进度") }
        } else {
            TextButton(onClick = {
                minutes = (time / 60).toString()
                seconds = (time % 60).toString().padStart(2, '0')
                editing = true
            }, modifier = Modifier.weight(1f)) {
                Column {
                    Text("手动计时", style = MaterialTheme.typography.labelSmall)
                    Text("${time / 60}:${(time % 60).toString().padStart(2, '0')}")
                }
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.Edit, "校准弹幕进度", Modifier.size(16.dp))
            }
            IconButton(onClick = { shift(-10_000) }) { Icon(Icons.Rounded.Replay10, "弹幕后退 10 秒") }
            val playing = clock.speed > 0f
            FilledIconButton(onClick = {
                val now = SystemClock.elapsedRealtime()
                changeClock(VideoClock(clock.at(now), now, if (playing) 0f else 1f))
            }) {
                if (playing) Icon(Icons.Rounded.Pause, "暂停弹幕") else Icon(Icons.Rounded.PlayArrow, "继续弹幕")
            }
            IconButton(onClick = { shift(10_000) }) { Icon(Icons.Rounded.Forward10, "弹幕前进 10 秒") }
        }
    }
}

internal fun manualPositionMs(minutes: String, seconds: String): Long? {
    val m = minutes.toLongOrNull()?.takeIf { it in 0..9999 } ?: return null
    val s = seconds.toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    return (m * 60 + s) * 1000
}

@Composable
private fun PanelShortcut(modifier: Modifier, icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
        Row(
            Modifier.heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = colors.primary)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun EpisodeTile(episode: DownloadEpisodeCandidate, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = !episode.unavailable,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        border = if (selected) BorderStroke(1.dp, colors.primary) else null
    ) {
        Column(Modifier.heightIn(min = 52.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("第 ${episode.episodeNumber} 集", style = MaterialTheme.typography.labelLarge)
            val title = stripSourceTag(episode.title)
            if (episode.unavailable) {
                Text("暂不可用", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            } else if (title.filterNot(Char::isWhitespace) != "第${episode.episodeNumber}集") {
                Text(title, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PanelTuning(
    state: OverlayPanelState,
    changeDisplay: (OverlayDisplaySetting, Int) -> Unit,
    resetDisplay: () -> Unit,
    changeOffset: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
            Column {
                Text(
                    if (state.display.customized) "仅当前播放器生效" else "当前跟随全局设置",
                    modifier = Modifier.padding(start = 16.dp, top = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                OverlayDisplayControls(state.display, changeDisplay)
                if (state.display.customized) TextButton(
                    onClick = resetDisplay, modifier = Modifier.align(Alignment.End).padding(end = 5.dp)
                ) { Text("恢复跟随全局") }
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
            Column {
                OverlayTuningRow("本集微调", overlayOffsetLabel(state.offset), state.query != null && state.offset > -120_000,
                    state.query != null && state.offset < 120_000) {
                    changeOffset(state.offset + it * 500)
                }
                if (state.offset != 0) TextButton(
                    onClick = { changeOffset(0) }, modifier = Modifier.align(Alignment.End).padding(end = 5.dp)
                ) { Text("清除本集微调") }
            }
        }
    }
}
