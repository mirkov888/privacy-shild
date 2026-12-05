package com.mora.shield

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

// =====================================================
// Otomatisasi — jalankan perintah shell Linux (chroot)
// saat kejadian perangkat terjadi: boot, ngecas mulai/
// berhenti, WiFi tersambung/putus, jam tertentu, dan
// notifikasi masuk. Aturan disimpan di SharedPreferences
// "mora_auto"; hasil jalan dicatat ke auto.log.
// =====================================================

data class AutoRule(
    val id: String,
    val name: String,
    val trigger: String,
    val param: String,
    val distro: String,
    val command: String,
    val enabled: Boolean
)

object Automation {
    private const val PREFS = "mora_auto"
    private const val KEY = "rules"
    const val LOG = "/sdcard/MoraBridge/auto.log"
    private const val BASE = "/data/local/mora-linux"

    val TRIGGERS = listOf(
        "boot" to "Saat boot",
        "charge:start" to "Ngecas mulai",
        "charge:stop" to "Ngecas berhenti",
        "wifi:connect" to "WiFi tersambung",
        "wifi:disconnect" to "WiFi putus",
        "time" to "Jam tertentu",
        "notif" to "Notifikasi masuk"
    )

    fun triggerLabel(trigger: String): String =
        TRIGGERS.firstOrNull { it.first == trigger }?.second ?: trigger

    fun load(ctx: Context): List<AutoRule> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val out = ArrayList<AutoRule>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    AutoRule(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        trigger = o.optString("trigger"),
                        param = o.optString("param"),
                        distro = o.optString("distro"),
                        command = o.optString("command"),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun save(ctx: Context, rules: List<AutoRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("trigger", r.trigger)
                    .put("param", r.param)
                    .put("distro", r.distro)
                    .put("command", r.command)
                    .put("enabled", r.enabled)
            )
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun fire(ctx: Context, trigger: String, pkg: String? = null) {
        load(ctx)
            .filter {
                it.enabled && it.trigger == trigger &&
                    (trigger != "notif" || it.param.isBlank() || (pkg?.contains(it.param) == true))
            }
            .forEach { runRule(it) }
    }

    fun fireTime(ctx: Context, ruleId: String) {
        load(ctx).firstOrNull { it.id == ruleId && it.enabled }?.let { runRule(it) }
        rescheduleAlarms(ctx)
    }

    fun runRule(rule: AutoRule) {
        Thread {
            val started = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val out = StringBuilder()
            var code = -1
            try {
                val r = "$BASE/${rule.distro}"
                Root.sh(ensureMountedScript(r))
                val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; " + rule.command
                val p = ProcessBuilder("su", "-c", "chroot $r /bin/sh -c " + Root.quote(inner))
                    .redirectErrorStream(true).start()
                val reader = Thread {
                    try {
                        p.inputStream.bufferedReader().forEachLine { out.appendLine(it) }
                    } catch (_: Exception) {
                    }
                }
                reader.start()
                if (p.waitFor(300, TimeUnit.SECONDS)) {
                    reader.join(2000)
                    code = p.exitValue()
                } else {
                    p.destroyForcibly()
                    code = -2
                }
            } catch (e: Exception) {
                out.appendLine("error: ${e.message}")
            }
            val firstLines = out.toString().lines().take(5).joinToString(" | ")
            appendLog("[$started] ${rule.name} (${rule.trigger}) -> kode $code: $firstLines")
        }.start()
    }

    private fun appendLog(line: String) {
        try {
            File(LOG).parentFile?.mkdirs()
            File(LOG).appendText(line + "\n")
        } catch (_: Exception) {
        }
    }

    fun readLog(): String = try {
        File(LOG).readText().lines().takeLast(60).joinToString("\n")
    } catch (_: Exception) {
        ""
    }

    fun rescheduleAlarms(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        load(ctx).filter { it.enabled && it.trigger == "time" }.forEach { rule ->
            val parts = rule.param.split(":")
            val h = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
            val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h)
                set(Calendar.MINUTE, m)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val intent = Intent(ctx, AutoReceiver::class.java).putExtra("ruleId", rule.id)
            val pi = PendingIntent.getBroadcast(
                ctx, rule.id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureMountedScript(r: String): String = """
        mkdir -p $r/proc $r/sys $r/dev $r/dev/pts $r/dev/shm $r/sdcard
        grep -q ' $r/proc ' /proc/mounts || mount -t proc proc $r/proc 2>/dev/null
        grep -q ' $r/sys ' /proc/mounts || mount -t sysfs sysfs $r/sys 2>/dev/null
        grep -q ' $r/dev ' /proc/mounts || mount -o bind /dev $r/dev 2>/dev/null
        grep -q ' $r/dev/pts ' /proc/mounts || mount -t devpts devpts $r/dev/pts 2>/dev/null
        grep -q ' $r/dev/shm ' /proc/mounts || mount -t tmpfs tmpfs $r/dev/shm 2>/dev/null
        grep -q ' $r/sdcard ' /proc/mounts || mount -o bind /sdcard $r/sdcard 2>/dev/null
        echo done
    """.trimIndent()
}

class AutoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ruleId = intent.getStringExtra("ruleId") ?: return
        Automation.fireTime(context, ruleId)
    }
}
