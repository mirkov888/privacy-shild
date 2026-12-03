package com.mora.shield

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import android.os.IBinder

/** Membaca events.log modul secara langsung dan menampilkan notifikasi. */
class EventService : Service() {
    @Volatile private var running = false
    private var proc: Process? = null
    private val lastShown = HashMap<String, Long>()
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> ScreenTimeTracker.setInteractive(context, true)
                Intent.ACTION_SCREEN_OFF -> ScreenTimeTracker.setInteractive(context, false)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notif.ensureChannels(this)
        startForeground(1, Notif.foreground(this))
        if (!running) { startReader(); startStats() }
        registerScreenReceiver()
        return START_STICKY
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiverRegistered = true
            ScreenTimeTracker.setInteractive(this, getSystemService(PowerManager::class.java).isInteractive)
        } catch (_: Exception) {
            // Screen Time card still samples while the UI is open.
        }
    }

    private fun startReader() {
        running = true
        val t = Thread {
            var backoff = 10000L
            while (running) {
                var gotLine = false
                try {
                    val p = ProcessBuilder("su", "-c", "tail -n 0 -F ${Ps.DATA}/events.log")
                        .redirectErrorStream(true).start()
                    proc = p
                    p.inputStream.bufferedReader().forEachLine { gotLine = true; handle(it) }
                    p.waitFor()
                } catch (e: Exception) {
                    // coba lagi setelah jeda
                }
                if (gotLine) backoff = 10000L
                if (running) {
                    try {
                        Thread.sleep(backoff)
                    } catch (e: InterruptedException) {
                        return@Thread
                    }
                    backoff = minOf(backoff * 2, 60000L)
                }
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun startStats() {
        val t = Thread {
            while (running) {
                try {
                    val prefs = getSharedPreferences("mora", Context.MODE_PRIVATE)
                    val rootAvailable = Root.available()
                    if (rootAvailable) maybePostDailySummary()
                    if (prefs.getBoolean("statnotif", true) && rootAvailable) {
                        val st = Notif.statsText(this)
                        val power = getSystemService(PowerManager::class.java)
                        val screen = ScreenTimeTracker.tick(this, power.isInteractive)
                        val screenLine = "Layar ${ScreenTimeTracker.format(screen.screenOnMs)} · standby ${ScreenTimeTracker.format(screen.standbyMs)}"
                        getSystemService(android.app.NotificationManager::class.java).notify(
                            1,
                            Notif.foreground(this, st.first, st.second + "\n" + screenLine)
                        )
                    }
                } catch (e: Exception) {
                    // abaikan; coba lagi menit depan
                }
                try {
                    Thread.sleep(60000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun maybePostDailySummary() {
        val now = java.util.Calendar.getInstance()
        if (now.get(java.util.Calendar.HOUR_OF_DAY) < 20) return
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(now.time)
        val prefs = getSharedPreferences("mora", Context.MODE_PRIVATE)
        if (prefs.getString("daily_summary_day", "") == day) return
        if (Notif.postDailySummary(this)) prefs.edit().putString("daily_summary_day", day).apply()
    }

    private fun handle(line: String) {
        val ev = Ps.parseEv(line) ?: return
        val prefs = getSharedPreferences("mora", Context.MODE_PRIVATE)
        val ignored: Set<String> = prefs.getStringSet("ignored", emptySet<String>()) ?: emptySet<String>()
        val key = ev.type + ":" + ev.pkg
        if (ignored.contains(key)) return
        // Jenis ini dihitung dalam ringkasan harian agar tidak mengirim satu notifikasi untuk setiap kejadian.
        if (ev.type in setOf("NETWATCH", "WIFITWIN", "PERMREVOKE", "TRAFSPIKE")) return
        val now = System.currentTimeMillis()
        val last = lastShown[key] ?: 0L
        if (now - last < 120000L) return
        lastShown[key] = now
        if (lastShown.size > 200) {
            val excess = lastShown.size - 200
            lastShown.entries.sortedBy { it.value }.take(excess).forEach { lastShown.remove(it.key) }
        }
        Notif.show(this, ev)
    }

    override fun onDestroy() {
        running = false
        proc?.destroy()
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        super.onDestroy()
    }
}
