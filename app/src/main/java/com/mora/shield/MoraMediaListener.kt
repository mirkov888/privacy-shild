package com.mora.shield

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Listener notifikasi yang diaktifkan pengguna: membaca sesi media aktif (Mora Audio)
 *  dan memicu aturan otomatisasi "notifikasi masuk". */
class MoraMediaListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        Automation.fire(this, "notif", pkg)
    }
}
