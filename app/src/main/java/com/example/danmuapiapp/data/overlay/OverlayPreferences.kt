package com.example.danmuapiapp.data.overlay

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.example.danmuapiapp.data.service.VideoShellInjectionConfigPublisher
import com.example.danmuapiapp.data.service.RuntimeModePrefs
import com.example.danmuapiapp.domain.model.RunMode
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class OverlayMode { Whitelist, Blacklist }
internal enum class OverlayWorkMode(val label: String) {
    Normal("普通"), Root("Root"), Lsposed("LSPosed");

    val usesSystemWindow get() = this != Lsposed
}

internal data class OverlayEnvironment(val runMode: RunMode, val lsposedActive: Boolean) {
    val defaultMode get() = when {
        lsposedActive -> OverlayWorkMode.Lsposed
        runMode == RunMode.Root -> OverlayWorkMode.Root
        else -> OverlayWorkMode.Normal
    }

    // Keep a deliberate choice across resumes, but follow a newly activated module or runtime change.
    fun resolve(saved: OverlayWorkMode?, previousDefault: OverlayWorkMode?): OverlayWorkMode = when {
        saved == null || previousDefault != defaultMode -> defaultMode
        saved == OverlayWorkMode.Root && runMode != RunMode.Root -> defaultMode
        saved == OverlayWorkMode.Lsposed && !lsposedActive -> defaultMode
        else -> saved
    }
}

internal data class OverlayConfig(
    val enabled: Boolean,
    val packages: Set<String>,
    val mode: OverlayMode = OverlayMode.Whitelist,
    val blocked: Set<String> = defaultBlocked
) {
    val activeList get() = if (mode == OverlayMode.Whitelist) packages else blocked
    val canWatch get() = enabled && (mode == OverlayMode.Blacklist || packages.isNotEmpty())
    fun withList(list: Set<String>) = if (mode == OverlayMode.Whitelist) copy(packages = list) else copy(blocked = list)
    fun allows(packageName: String?): Boolean {
        if (!enabled || packageName.isNullOrBlank() || packageName in nativeHosts) return false
        return if (mode == OverlayMode.Whitelist) packageName in packages
            else packageName !in blocked
    }

    companion object {
        // These hosts have a working native delivery path in this project.
        val nativeHosts = setOf("com.fongmi.android.tv", "com.fongmi.android.tw", "com.github.tvbox.osc",
            "com.newbox.mobile", "com.truthvision.homecare.nb.bn")
        val defaultAllowed = setOf(FILMLY)
        val defaultBlocked = setOf("tv.danmaku.bili", "com.tencent.qqlive", "com.youku.phone",
            "com.qiyi.video", "com.hunantv.imgo.activity")
    }
}

internal data class OverlayStyle(val size: Int = 19, val speedQuarter: Int = 4, val rows: Int = 0, val weight: Int = 300) {
    val travelMs get() = TRAVEL_MS * 4 / speedQuarter
    fun bounded() = OverlayStyle(
        size.coerceIn(OverlayDisplaySetting.Size.range),
        speedQuarter.coerceIn(OverlayDisplaySetting.Speed.range),
        rows.coerceIn(OverlayDisplaySetting.Rows.range),
        weight.coerceIn(OverlayDisplaySetting.Weight.range)
    )
}

internal enum class OverlayDisplaySetting(
    val key: String,
    val default: Int,
    val range: IntRange,
    val step: Int = 1
) {
    Size("style.size", 19, 12..36),
    Speed("style.speed", 4, 2..12),
    Rows("style.rows", 0, 0..16),
    Weight("style.weight", 300, 200..700, step = 100),
    Offset("style.offset", 0, -120_000..120_000, step = 500);

    fun playerKey(pkg: String) = "style.player/$pkg/$key"
}

internal data class OverlayDisplaySettings(
    val style: OverlayStyle = OverlayStyle(),
    val offsetMs: Int = 0,
    val customized: Boolean = false
) {
    operator fun get(setting: OverlayDisplaySetting): Int = when (setting) {
        OverlayDisplaySetting.Size -> style.size
        OverlayDisplaySetting.Speed -> style.speedQuarter
        OverlayDisplaySetting.Rows -> style.rows
        OverlayDisplaySetting.Weight -> style.weight
        OverlayDisplaySetting.Offset -> offsetMs
    }
}

internal data class OverlayButtonVisibility(
    val hiddenPackages: Set<String> = emptySet(),
    val showInBlacklist: Boolean = true
) {
    fun shows(mode: OverlayMode, pkg: String): Boolean =
        if (mode == OverlayMode.Whitelist) pkg !in hiddenPackages else showInBlacklist
}

internal object OverlayPreferences {
    const val LSPOSED_ENABLED_KEY = "lsposed_overlay_enabled"
    private const val WORK_MODE_KEY = "overlay_work_mode"
    private const val DEFAULT_MODE_KEY = "overlay_default_mode"
    const val FILMLY_CLOCK_ENABLED = "overlay_filmly_clock_enabled"
    const val REMOTE_KEY = "overlay_player_packages"
    const val HIDDEN_BUTTONS_KEY = "hidden_button_packages"
    const val BLACKLIST_BUTTON_KEY = "show_button_in_blacklist"
    private val packagePattern = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")
    fun validPackage(value: String) = packagePattern.matches(value)
    fun prefs(context: Context) = context.getSharedPreferences("player_danmu_overlay", Context.MODE_PRIVATE)

    fun isLsposedEnabled(context: Context) = prefs(context).getBoolean(LSPOSED_ENABLED_KEY, false)

    private fun SharedPreferences.mode(key: String): OverlayWorkMode? {
        val name = getString(key, null)
        return OverlayWorkMode.entries.firstOrNull { it.name == name }
    }

    fun workMode(context: Context): OverlayWorkMode = prefs(context).mode(WORK_MODE_KEY)
        ?: if (isLsposedEnabled(context)) OverlayWorkMode.Lsposed
        else OverlayEnvironment(RuntimeModePrefs.get(context), false).defaultMode

    fun resolveMode(context: Context, environment: OverlayEnvironment): OverlayWorkMode = prefs(context).let {
        environment.resolve(it.mode(WORK_MODE_KEY), it.mode(DEFAULT_MODE_KEY))
    }

    fun storeMode(context: Context, mode: OverlayWorkMode, environment: OverlayEnvironment) {
        val preferences = prefs(context)
        if (preferences.mode(WORK_MODE_KEY) == mode && preferences.mode(DEFAULT_MODE_KEY) == environment.defaultMode) return
        preferences.edit().putString(WORK_MODE_KEY, mode.name)
            .putString(DEFAULT_MODE_KEY, environment.defaultMode.name)
            .remove("root_overlay_activation_pending").apply()
        if (mode.usesSystemWindow) {
            OverlayStatus.reconnectIfNeeded(context)
        } else {
            runCatching {
                NotificationListenerService.requestUnbind(
                    ComponentName(context, PlayerOverlayService::class.java)
                )
            }
        }
    }

    fun read(context: Context) = prefs(context).let {
        OverlayConfig(it.getBoolean("enabled", false), it.getStringSet("packages", OverlayConfig.defaultAllowed).orEmpty().toSet(),
            if (it.getBoolean("blacklist", false)) OverlayMode.Blacklist else OverlayMode.Whitelist,
            it.getStringSet("blocked", OverlayConfig.defaultBlocked).orEmpty().toSet())
    }

    fun save(
        context: Context,
        config: OverlayConfig,
        playerName: Pair<String, String>? = null,
        hiddenButtonPackages: Set<String>? = null
    ): OverlayConfig {
        val allowed = if (config.enabled && !OverlayPermissions.read(context).ready) {
            config.copy(enabled = false)
        } else config
        val prefs = prefs(context)
        val edit = prefs.edit().putBoolean("enabled", allowed.enabled).putStringSet("packages", allowed.packages)
        edit.putBoolean("blacklist", allowed.mode == OverlayMode.Blacklist).putStringSet("blocked", allowed.blocked)
        val previous = read(context)
        for (removed in (previous.packages + previous.blocked) - (allowed.packages + allowed.blocked)) {
            edit.remove("name/$removed")
        }
        playerName?.let { (pkg, name) -> edit.putString("name/$pkg", name) }
        val hidden = hiddenButtonPackages ?: buttonVisibility(context).hiddenPackages
        val kept = hidden intersect allowed.packages
        if (hiddenButtonPackages != null || kept != hidden) edit.putStringSet(HIDDEN_BUTTONS_KEY, kept)
        edit.apply()
        VideoShellInjectionConfigPublisher.publishOverlayAsync(context)
        OverlayStatus.reconnectIfNeeded(context)
        return allowed
    }

    fun displaySettings(context: Context, pkg: String? = null) = displaySettings(prefs(context), pkg)

    internal fun displaySettings(prefs: SharedPreferences, pkg: String?): OverlayDisplaySettings {
        fun value(setting: OverlayDisplaySetting): Int {
            val default = prefs.getInt(setting.key, setting.default)
            val playerKey = pkg?.let(setting::playerKey)
            return (playerKey?.let { prefs.getInt(it, default) } ?: default).coerceIn(setting.range)
        }
        return OverlayDisplaySettings(
            style = OverlayStyle(
                size = value(OverlayDisplaySetting.Size),
                speedQuarter = value(OverlayDisplaySetting.Speed),
                rows = value(OverlayDisplaySetting.Rows),
                weight = value(OverlayDisplaySetting.Weight)
            ),
            offsetMs = value(OverlayDisplaySetting.Offset),
            customized = pkg != null && OverlayDisplaySetting.entries.any { prefs.contains(it.playerKey(pkg)) }
        )
    }

    fun adjustDisplay(context: Context, pkg: String?, setting: OverlayDisplaySetting, direction: Int) =
        adjustDisplay(prefs(context), pkg, setting, direction)

    internal fun adjustDisplay(prefs: SharedPreferences, pkg: String?, setting: OverlayDisplaySetting, direction: Int) {
        val defaults = prefs.getInt(setting.key, setting.default)
        val key = pkg?.let(setting::playerKey) ?: setting.key
        val current = prefs.getInt(key, defaults).coerceIn(setting.range)
        val adjusted = (current + direction * setting.step).coerceIn(setting.range)
        if (adjusted != current) {
            prefs.edit().putInt(key, adjusted).apply()
        }
    }

    fun resetPlayerDisplay(context: Context, pkg: String) = resetPlayerDisplay(prefs(context), pkg)

    internal fun resetPlayerDisplay(prefs: SharedPreferences, pkg: String) {
        val edit = prefs.edit()
        for (setting in OverlayDisplaySetting.entries) edit.remove(setting.playerKey(pkg))
        edit.apply()
    }

    fun offset(context: Context, episode: EpisodeQuery) =
        prefs(context).getInt("offset/${episode.pkg}/${episode.title}", 0).coerceIn(-120_000, 120_000)

    fun saveOffset(context: Context, episode: EpisodeQuery, ms: Int) {
        val key = "offset/${episode.pkg}/${episode.title}"
        val edit = prefs(context).edit()
        if (ms == 0) edit.remove(key) else edit.putInt(key, ms.coerceIn(-120_000, 120_000))
        edit.apply()
    }

    fun choice(context: Context, query: EpisodeQuery): OverlayChoice? {
        val prefs = prefs(context)
        val path = "match/${query.pkg}/${query.title}"
        val id = prefs.getLong("$path/id", 0)
        return if (id > 0) OverlayChoice(id, prefs.getString("$path/label", "").orEmpty()) else null
    }

    fun saveChoice(context: Context, query: EpisodeQuery, choice: OverlayChoice?) {
        val path = "match/${query.pkg}/${query.title}"
        prefs(context).edit().apply {
            if (choice == null) { remove("$path/id"); remove("$path/label") }
            else { putLong("$path/id", choice.id); putString("$path/label", choice.label) }
        }.apply()
    }

    fun playerName(context: Context, pkg: String): String =
        prefs(context).getString("name/$pkg", null) ?: if (pkg == FILMLY) "网易爆米花" else ""

    fun buttonVisibility(context: Context) = prefs(context).let {
        OverlayButtonVisibility(
            it.getStringSet(HIDDEN_BUTTONS_KEY, emptySet()).orEmpty().toSet(),
            it.getBoolean(BLACKLIST_BUTTON_KEY, true)
        )
    }

    fun setBlacklistButtonVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(BLACKLIST_BUTTON_KEY, visible).apply()
    }
}

internal enum class OverlayPermission(val label: String) {
    Notifications("通知使用权"),
    Usage("使用情况访问权"),
    Window("显示在其他应用上层")
}

internal data class OverlayPermissions(
    val notifications: Boolean,
    val usage: Boolean,
    val window: Boolean
) {
    val ready get() = notifications && usage && window
    val missing get() = buildList {
        if (!notifications) add(OverlayPermission.Notifications)
        if (!usage) add(OverlayPermission.Usage)
        if (!window) add(OverlayPermission.Window)
    }

    companion object {
        @Suppress("DEPRECATION")
        fun read(context: Context): OverlayPermissions {
            val component = ComponentName(context, PlayerOverlayService::class.java)
            val listeners = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val ops = context.getSystemService(AppOpsManager::class.java)
            return OverlayPermissions(
                listeners.split(':').any { ComponentName.unflattenFromString(it) == component },
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED,
                Settings.canDrawOverlays(context)
            )
        }
    }
}

internal object OverlayStatus {
    val connected = MutableStateFlow(false)
    val lastResult = MutableStateFlow("")
    val lastRateSync = MutableStateFlow<OverlayRateSync?>(null)

    fun reconnectIfNeeded(context: Context) {
        if (!OverlayPreferences.workMode(context).usesSystemWindow || connected.value ||
            !OverlayPreferences.read(context).enabled || !OverlayPermissions.read(context).notifications) return
        runCatching { NotificationListenerService.requestRebind(ComponentName(context, PlayerOverlayService::class.java)) }
    }
}
