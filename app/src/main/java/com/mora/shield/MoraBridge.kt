package com.mora.shield

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.FileObserver
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.Locale

// =====================================================
// MoraBridge — jembatan perintah mora-* dari shell Linux
// (chroot) ke Android. Skrip di chroot menulis berkas
// permintaan ke /sdcard/MoraBridge/req, aplikasi ini
// menjalankannya dan menulis balasan ke .../res.
// Perintah: notify, torch, battery, clip, say.
// =====================================================

object MoraBridge {
    const val DIR = "/sdcard/MoraBridge"
    private const val REQ = "$DIR/req"
    private const val RES = "$DIR/res"
    private const val CHANNEL = "mora_bridge"

    @Volatile private var observer: FileObserver? = null
    @Volatile private var tts: TextToSpeech? = null
    private var notifId = 7000

    @Suppress("DEPRECATION")
    fun start(context: Context) {
        if (observer != null) return
        val app = context.applicationContext
        try {
            File(REQ).mkdirs()
            File(RES).mkdirs()
            ensureChannel(app)
            File(REQ).listFiles()?.forEach { handle(app, it) }
            val obs = object : FileObserver(REQ, CREATE or MOVED_TO or CLOSE_WRITE) {
                override fun onEvent(event: Int, path: String?) {
                    if (path.isNullOrBlank() || path.endsWith(".tmp")) return
                    val f = File(REQ, path)
                    Thread { handle(app, f) }.start()
                }
            }
            obs.startWatching()
            observer = obs
        } catch (_: Exception) {
            // jembatan opsional; aplikasi tetap jalan tanpanya
        }
    }

    fun stop() {
        observer?.stopWatching()
        observer = null
    }

    private fun ensureChannel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Perintah mora-*", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun handle(context: Context, file: File) {
        try {
            if (!file.exists() || !file.isFile) return
            val text = file.readText().trim()
            val id = file.name
            file.delete()
            if (text.isBlank()) return
            val cmd = text.substringBefore(' ').trim().lowercase()
            val arg = text.substringAfter(' ', "").trim()
            val result = execute(context, cmd, arg)
            File(RES).mkdirs()
            File(RES, id).writeText(result)
        } catch (_: Exception) {
        }
    }

    private fun execute(context: Context, cmd: String, arg: String): String = try {
        when (cmd) {
            "notify" -> {
                postNotify(context, arg.ifBlank { "Mora Bridge" })
                "ok"
            }
            "torch" -> torch(context, arg.lowercase() != "off")
            "battery" -> battery(context)
            "clip" -> clip(context, arg)
            "say" -> say(context, arg)
            else -> "error: perintah tidak dikenal: $cmd"
        }
    } catch (e: Exception) {
        "error: ${e.message}"
    }

    private fun postNotify(context: Context, text: String) {
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Mora Bridge")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(notifId++, n)
    }

    private fun torch(context: Context, on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "error: tidak ada flash"
        cm.setTorchMode(camId, on)
        return if (on) "senter nyala" else "senter mati"
    }

    private fun battery(context: Context): String {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val st = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "mengisi"
            BatteryManager.BATTERY_STATUS_FULL -> "penuh"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "memakai baterai"
            else -> "tidak diketahui"
        }
        return "$pct% ($st)"
    }

    private fun clip(context: Context, arg: String): String {
        val cm = context.getSystemService(ClipboardManager::class.java)
        return when {
            arg.startsWith("set ") -> {
                cm.setPrimaryClip(ClipData.newPlainText("mora", arg.removePrefix("set ")))
                "ok"
            }
            arg == "get" -> cm.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
            else -> "error: pakai 'clip set <teks>' atau 'clip get'"
        }
    }

    private fun say(context: Context, text: String): String {
        if (text.isBlank()) return "error: teks kosong"
        val engine = tts
        if (engine == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale("id", "ID")
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mora-say")
                }
            }
            return "ok (TTS dimulai)"
        }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mora-say")
        return "ok"
    }
}
