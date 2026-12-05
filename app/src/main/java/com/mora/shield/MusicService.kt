package com.mora.shield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder

// =====================================================
// Layanan latar pemutar musik: notifikasi kontrol
// (sebelumnya / putar-jeda / berikutnya / berhenti).
// =====================================================

class MusicService : Service() {
    companion object {
        const val ACTION_TOGGLE = "com.mora.shield.MUSIC_TOGGLE"
        const val ACTION_NEXT = "com.mora.shield.MUSIC_NEXT"
        const val ACTION_PREV = "com.mora.shield.MUSIC_PREV"
        const val ACTION_STOP = "com.mora.shield.MUSIC_STOP"
        private const val CHANNEL_ID = "mora_music"
        private const val NOTIF_ID = 4201
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pemutar Musik Mora", NotificationManager.IMPORTANCE_LOW)
        )
        MusicEngine.onStateChanged = { updateNotification() }
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> MusicEngine.toggle()
            ACTION_NEXT -> MusicEngine.next()
            ACTION_PREV -> MusicEngine.previous()
            ACTION_STOP -> {
                MusicEngine.stopPlayback()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        updateNotification()
        return START_STICKY
    }

    override fun onDestroy() {
        MusicEngine.onStateChanged = null
        super.onDestroy()
    }

    private fun pendingAction(action: String, code: Int): PendingIntent {
        val intent = Intent(this, MusicService::class.java).setAction(action)
        return PendingIntent.getService(this, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildNotification(): Notification {
        val song = MusicEngine.currentSong
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(song?.title ?: "Pemutar Musik Mora")
            .setContentText(song?.artist?.takeIf { it.isNotBlank() } ?: "Mora Shield")
            .setContentIntent(openIntent)
            .setOngoing(MusicEngine.isPlaying)
            .addAction(android.R.drawable.ic_media_previous, "Sebelumnya", pendingAction(ACTION_PREV, 1))
            .addAction(
                if (MusicEngine.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (MusicEngine.isPlaying) "Jeda" else "Putar",
                pendingAction(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Berikutnya", pendingAction(ACTION_NEXT, 3))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Berhenti", pendingAction(ACTION_STOP, 4))
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {
        }
    }
}
