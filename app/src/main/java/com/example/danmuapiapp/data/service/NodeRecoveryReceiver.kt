package com.example.danmuapiapp.data.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date

internal fun recoveryCooldownMs(consecutiveAttempts: Int): Long =
    60_000L shl (consecutiveAttempts - 1).coerceIn(0, 4)

/** 只由主进程读写。记录已投递的恢复请求，不把投递当成启动成功。 */
internal object NodeRecoveryHistory {
    val summary = MutableStateFlow("暂无自动恢复请求")
    private fun prefs(context: Context) = context.getSharedPreferences("node_recovery", Context.MODE_PRIVATE)

    fun refresh(context: Context) {
        val p = prefs(context)
        val last = p.getLong("last", 0L)
        if (last <= 0L) return
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last))
        summary.value = "自动恢复已请求 ${p.getInt("count", 0)} 次 · 最近 $date\n${p.getString("reason", "")}"
    }

    fun claim(context: Context): Boolean {
        val p = prefs(context)
        val now = SystemClock.elapsedRealtime()
        val previous = p.getLong("attempt", -1L)
        val elapsed = now - previous
        val streak = if (previous < 0 || elapsed !in 0L..1_800_000L) 0 else p.getInt("streak", 0)
        if (streak > 0 && elapsed < recoveryCooldownMs(streak)) return false
        return p.edit().putLong("attempt", now).putInt("streak", streak + 1).commit()
    }

    fun record(context: Context, reason: String) {
        val p = prefs(context)
        p.edit().putLong("last", System.currentTimeMillis()).putString("reason", reason)
            .putInt("count", p.getInt("count", 0) + 1).apply()
        refresh(context)
    }
}

/** 普通模式只接受显式应用内事件。 */
class NodeRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pid = intent.getIntExtra("pid", 0)
        val port = intent.getIntExtra("port", 0)
        val started = intent.getLongExtra("started", -1L)
        val pending = goAsync()
        Thread {
            try {
                if (pid > 0) {
                    NodeHeartbeatRecovery.tick(app, "本机接口连续超时", pid, port, started) {
                        !NodeKeepAlivePrefs.usesIndependentRuntime(app)
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
