package com.example.danmuapiapp.ui.screen.config

import com.example.danmuapiapp.ui.component.AppDialog
import com.example.danmuapiapp.ui.component.AppDialogStyle
import com.example.danmuapiapp.ui.component.AppDialogTone
import com.example.danmuapiapp.ui.component.AppGlassSurface

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.danmuapiapp.ui.component.AdminModeRequiredDialog
import com.example.danmuapiapp.ui.component.AdminModeRequiredPrompt
import com.example.danmuapiapp.ui.component.AdminModeRequiredTarget
import com.example.danmuapiapp.ui.component.adminModeRequiredPrompt
import com.example.danmuapiapp.ui.component.liquid.AppGlassButton
import com.example.danmuapiapp.ui.component.liquid.AppGlassIconButton
import com.example.danmuapiapp.domain.model.EnvType
import com.example.danmuapiapp.domain.model.EnvVarDef
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val KEY_SOURCE_ORDER = "SOURCE_ORDER"
internal const val KEY_BILIBILI_COOKIE = "BILIBILI_COOKIE"
internal const val KEY_MERGE_SOURCE_PAIRS = "MERGE_SOURCE_PAIRS"
internal const val KEY_CUSTOM_MERGE_RULES = "CUSTOM_MERGE_RULES"
internal const val KEY_DANMU_OFFSET = "DANMU_OFFSET"
internal const val KEY_MATCH_PLATFORM_RULES = "MATCH_PLATFORM_RULES"
internal const val KEY_PLATFORM_ORDER = "PLATFORM_ORDER"
internal const val KEY_TITLE_PLATFORM_MAP = "TITLE_PLATFORM_MAP"
internal const val KEY_TITLE_MAPPING_TABLE = "TITLE_MAPPING_TABLE"
internal const val KEY_AUTO_MATCH_MAPPING_TABLE = "AUTO_MATCH_MAPPING_TABLE"
internal const val KEY_TITLE_PLATFORM_OFFSET_TABLE = "TITLE_PLATFORM_OFFSET_TABLE"
internal const val KEY_VOD_SERVERS = "VOD_SERVERS"
internal const val KEY_SOURCE_DETAIL_CONCURRENCY_BY_SOURCE = "SOURCE_DETAIL_CONCURRENCY_BY_SOURCE"
internal const val KEY_BLOCKED_WORDS = "BLOCKED_WORDS"
internal const val KEY_IP_BLACKLIST = "IP_BLACKLIST"
internal const val KEY_AI_API_KEY = "AI_API_KEY"
internal const val KEY_DANDANPLAY_ACCOUNT = "DANDANPLAY_ACCOUNT"
internal const val KEY_DANDANPLAY_PASSWORD = "DANDANPLAY_PASSWORD"
internal const val KEY_COLOR_POOL = "COLOR_POOL"
internal const val KEY_ANIME_TITLE_FILTER = "ANIME_TITLE_FILTER"
internal const val KEY_EPISODE_TITLE_FILTER = "EPISODE_TITLE_FILTER"
internal const val KEY_TITLE_NOISE_FILTER = "TITLE_NOISE_FILTER"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConfigScreen(
    onBack: () -> Unit,
    onOpenAdminMode: () -> Unit,
    viewModel: ConfigViewModel = hiltViewModel()
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val envVars by viewModel.envVars.collectAsStateWithLifecycle()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val isCatalogLoading by viewModel.isCatalogLoading.collectAsStateWithLifecycle()
    val rawContent by viewModel.rawContent.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val editingVar by viewModel.editingVar.collectAsStateWithLifecycle()
    val isRawMode by viewModel.isRawMode.collectAsStateWithLifecycle()
    val adminState by viewModel.adminSessionState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.reload()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.reload()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val filteredCatalog = remember(catalog, searchQuery, envVars) {
        val q = searchQuery.lowercase()
        val items = if (catalog.isNotEmpty()) catalog else {
            envVars.keys.map { key -> EnvVarDef(key, "other", EnvType.TEXT, key) }
        }
        if (q.isBlank()) items
        else items.filter {
            it.key.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    val grouped = remember(filteredCatalog) { filteredCatalog.groupBy { it.category } }
    val configuredCount = filteredCatalog.count { !envVars[it.key].isNullOrBlank() }
    val totalCount = filteredCatalog.size
    var adminRequiredPrompt by remember { mutableStateOf<AdminModeRequiredPrompt?>(null) }
    var pendingDeleteVar by remember { mutableStateOf<EnvVarDef?>(null) }

    val categoryLabels = mapOf(
        "api" to "API 配置",
        "source" to "数据源",
        "match" to "匹配",
        "danmu" to "弹幕",
        "cache" to "缓存",
        "system" to "系统",
        "vod" to "VOD",
        "bilibili" to "Bilibili",
        "proxy" to "代理",
        "log" to "日志",
        "other" to "其他"
    )

    val selectedDef = editingVar?.let { selected -> catalog.firstOrNull { it.key == selected.key } ?: selected }
    if (selectedDef != null && adminState.isAdminMode) {
        EnvVarEditDialog(
            def = selectedDef,
            currentValue = envVars[selectedDef.key].orEmpty(),
            categoryLabel = categoryLabels[selectedDef.category] ?: selectedDef.category,
            onSave = { value ->
                viewModel.setValue(selectedDef.key, value)
                viewModel.closeEditor()
            },
            onDismiss = { viewModel.closeEditor() },
            onRefreshMapping = viewModel::refreshRemoteMapping,
            onGenerateBiliQr = { viewModel.generateBilibiliQr() },
            onPollBiliQr = { key -> viewModel.pollBilibiliQr(key) },
            onVerifyBiliCookie = { cookie -> viewModel.verifyBilibiliCookie(cookie) },
            aiSettings = AiTestSettings(
                protocols = catalog.firstOrNull { it.key == "AI_PROVIDER" }?.options.orEmpty(),
                provider = envVars["AI_PROVIDER"].orEmpty().trim().lowercase().ifBlank { "openai" },
                baseUrl = envVars["AI_BASE_URL"].orEmpty(),
                model = envVars["AI_MODEL"].orEmpty()
            ),
            onVerifyAiConnectivity = viewModel::verifyAiConnectivity,
            dandanplayAccount = envVars[KEY_DANDANPLAY_ACCOUNT].orEmpty(),
            onVerifyDandanplayAccount = { account, password ->
                viewModel.verifyDandanplayAccount(account, password)
            },
            onFetchRecentAnimeCache = { viewModel.fetchRecentAnimeCache() }
        )
    }

    adminRequiredPrompt?.let { prompt ->
        AdminModeRequiredDialog(
            prompt = prompt,
            onOpenAdminMode = onOpenAdminMode,
            onDismiss = { adminRequiredPrompt = null }
        )
    }

    pendingDeleteVar?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDeleteVar = null },
            style = AppDialogStyle.Confirm,
            tone = AppDialogTone.Danger,
            title = { Text("确认清除") },
            text = { Text("确定要从 .env 中删除 ${target.key} 吗？") },
            confirmButton = {
                AppGlassButton(
                    onClick = {
                        viewModel.deleteKey(target.key)
                        pendingDeleteVar = null
                    },
                    tint = MaterialTheme.colorScheme.error
                ) {
                    Text("清除")
                }
            },
            dismissButton = {
                AppGlassButton(onClick = { pendingDeleteVar = null }) { Text("取消") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppGlassIconButton(
                    onClick = onBack,
                    size = 36.dp
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", Modifier.size(18.dp))
                }
                Column {
                    Text("配置管理", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "$totalCount 项配置 · $configuredCount 已设置",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppGlassIconButton(
                    onClick = { viewModel.toggleRawMode() },
                    size = 36.dp
                ) {
                    Icon(
                        if (isRawMode) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.Code,
                        if (isRawMode) "可视化模式" else "源码模式",
                        Modifier.size(18.dp)
                    )
                }
                AppGlassIconButton(
                    onClick = { viewModel.reload() },
                    size = 36.dp
                ) {
                    Icon(Icons.Rounded.Refresh, "刷新", Modifier.size(18.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (!adminState.isAdminMode) {
            AppGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.AdminPanelSettings,
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "当前为只读模式",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "请先开启管理员模式后再编辑敏感配置。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AppGlassButton(onClick = onOpenAdminMode) {
                        Text("去开启")
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (isRawMode) {
            RawEditMode(
                rawContent = rawContent,
                onSave = { viewModel.saveRawContent(it) },
                onRequireAdminMode = {
                    adminRequiredPrompt = adminModeRequiredPrompt(
                        target = AdminModeRequiredTarget.RawConfig,
                        hasAdminTokenConfigured = adminState.hasAdminTokenConfigured
                    )
                },
                envFilePath = viewModel.getEnvFilePath(),
                editable = adminState.isAdminMode,
                modifier = Modifier.weight(1f)
            )
        } else {
            VisualEditMode(
                grouped = grouped,
                categoryLabels = categoryLabels,
                envVars = envVars,
                searchQuery = searchQuery,
                onSearchChange = { viewModel.setSearch(it) },
                onEditVar = { def ->
                    if (adminState.isAdminMode) {
                        viewModel.openEditor(def)
                    } else {
                        adminRequiredPrompt = adminModeRequiredPrompt(
                            target = AdminModeRequiredTarget.ConfigItem(def.key),
                            hasAdminTokenConfigured = adminState.hasAdminTokenConfigured
                        )
                    }
                },
                onDeleteVar = { def ->
                    if (adminState.isAdminMode) {
                        pendingDeleteVar = def
                    } else {
                        adminRequiredPrompt = adminModeRequiredPrompt(
                            target = AdminModeRequiredTarget.ConfigItem(def.key),
                            hasAdminTokenConfigured = adminState.hasAdminTokenConfigured
                        )
                    }
                },
                editable = adminState.isAdminMode,
                isCatalogLoading = isCatalogLoading,
                catalogEmpty = catalog.isEmpty(),
                modifier = Modifier.weight(1f)
            )
        }
    }
}
