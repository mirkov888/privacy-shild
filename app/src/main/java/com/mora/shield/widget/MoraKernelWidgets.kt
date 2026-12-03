package com.mora.shield.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.mora.shield.KernelManager
import com.mora.shield.MainActivity
import com.mora.shield.R

// =====================================================
// Widget kernel: Performa (profil sekali ketuk),
// Aksi Cepat (bersihkan RAM, refresh rate, buka layar),
// Statistik Live (baterai/RAM/suhu, ketuk untuk segar).
// =====================================================

private fun openAppPending(ctx: Context, route: Int, req: Int): PendingIntent {
    val intent = Intent(ctx, MainActivity::class.java).putExtra("route", route)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    return PendingIntent.getActivity(ctx, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun actionPending(ctx: Context, cls: Class<*>, action: String, req: Int): PendingIntent {
    val intent = Intent(ctx, cls).setAction(action)
    return PendingIntent.getBroadcast(ctx, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class PerformanceWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val profile = when (intent.action) {
            ACTION_BATTERY -> "battery"
            ACTION_BALANCED -> "balanced"
            ACTION_PERFORMANCE -> "performance"
            else -> null
        }
        if (profile != null) {
            Thread {
                KernelManager.applyProfile(profile)
                updateAll(context)
            }.start()
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    private fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, PerformanceWidget::class.java)).forEach { update(context, manager, it) }
    }

    private fun update(context: Context, manager: AppWidgetManager, id: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_performance)
        val active = runCatching { KernelManager.activeProfile() }.getOrDefault("balanced")
        views.setTextViewText(R.id.widget_perf_status, "Profil: " + when (active) {
            "performance" -> "Performa"; "battery" -> "Hemat"; else -> "Seimbang"
        })
        views.setOnClickPendingIntent(R.id.widget_perf_battery, actionPending(context, PerformanceWidget::class.java, ACTION_BATTERY, 11))
        views.setOnClickPendingIntent(R.id.widget_perf_balanced, actionPending(context, PerformanceWidget::class.java, ACTION_BALANCED, 12))
        views.setOnClickPendingIntent(R.id.widget_perf_performance, actionPending(context, PerformanceWidget::class.java, ACTION_PERFORMANCE, 13))
        views.setOnClickPendingIntent(R.id.widget_perf_open, openAppPending(context, 27, 14))
        manager.updateAppWidget(id, views)
    }

    companion object {
        const val ACTION_BATTERY = "com.mora.shield.widget.PROFILE_BATTERY"
        const val ACTION_BALANCED = "com.mora.shield.widget.PROFILE_BALANCED"
        const val ACTION_PERFORMANCE = "com.mora.shield.widget.PROFILE_PERFORMANCE"
    }
}

class QuickActionsWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_CLEAR_RAM -> Thread {
                val msg = KernelManager.clearRam()
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", msg).apply()
                updateAll(context)
            }.start()
            ACTION_REFRESH_RATE -> Thread {
                val (peak, _) = KernelManager.refreshRate()
                val next = when (peak) { "60" -> 90; "90" -> 120; "120" -> null; else -> 60 }
                val msg = KernelManager.setRefreshRate(next)
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", msg).apply()
                updateAll(context)
            }.start()
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    private fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, QuickActionsWidget::class.java)).forEach { update(context, manager, it) }
    }

    private fun update(context: Context, manager: AppWidgetManager, id: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_actions)
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last", "") ?: ""
        views.setTextViewText(R.id.widget_quick_status, last.ifBlank { "Aksi cepat Mora Shield" })
        views.setOnClickPendingIntent(R.id.widget_quick_ram, actionPending(context, QuickActionsWidget::class.java, ACTION_CLEAR_RAM, 21))
        views.setOnClickPendingIntent(R.id.widget_quick_rr, actionPending(context, QuickActionsWidget::class.java, ACTION_REFRESH_RATE, 22))
        views.setOnClickPendingIntent(R.id.widget_quick_terminal, openAppPending(context, 8, 23))
        views.setOnClickPendingIntent(R.id.widget_quick_game, openAppPending(context, 28, 24))
        manager.updateAppWidget(id, views)
    }

    companion object {
        const val PREFS = "mora_widget_quick"
        const val ACTION_CLEAR_RAM = "com.mora.shield.widget.CLEAR_RAM"
        const val ACTION_REFRESH_RATE = "com.mora.shield.widget.REFRESH_RATE"
    }
}

class LiveStatsWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) Thread { updateAll(context) }.start()
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Thread { ids.forEach { update(context, manager, it) } }.start()
    }

    private fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, LiveStatsWidget::class.java)).forEach { update(context, manager, it) }
    }

    private fun update(context: Context, manager: AppWidgetManager, id: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_live_stats)
        val (cap, temp) = runCatching { KernelManager.battery() }.getOrDefault(Pair(-1, -1))
        val ram = runCatching { KernelManager.ramPercent() }.getOrDefault(-1)
        val cpuTemp = runCatching {
            KernelManager.thermal().lines().mapNotNull { it.substringAfter('=', "").toIntOrNull() }
                .maxOrNull()?.let { if (it > 1000) it / 1000 else it } ?: -1
        }.getOrDefault(-1)
        views.setTextViewText(R.id.widget_stats_battery, "Baterai: " + if (cap >= 0) "$cap%" else "—")
        views.setTextViewText(R.id.widget_stats_ram, "RAM: " + if (ram >= 0) "$ram%" else "—")
        views.setTextViewText(R.id.widget_stats_temp, "Suhu: " + when {
            cpuTemp >= 0 -> "$cpuTemp°C"; temp >= 0 -> "$temp°C"; else -> "—"
        })
        views.setOnClickPendingIntent(R.id.widget_stats_root, actionPending(context, LiveStatsWidget::class.java, ACTION_REFRESH, 31))
        views.setOnClickPendingIntent(R.id.widget_stats_open, openAppPending(context, 1, 32))
        manager.updateAppWidget(id, views)
    }

    companion object {
        const val ACTION_REFRESH = "com.mora.shield.widget.STATS_REFRESH"
    }
}
