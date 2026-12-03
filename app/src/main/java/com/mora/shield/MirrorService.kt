package com.mora.shield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Keadaan bersama antara MirrorService dan MirrorScreen. */
object MirrorState {
    @Volatile var running = false
    @Volatile var port = 8080
    @Volatile var clients = 0
    @Volatile var latestFrame: ByteArray? = null
    @Volatile var frameSeq = 0L
}

/**
 * Layanan mirror layar: menangkap layar lewat MediaProjection lalu menyiarkannya
 * sebagai MJPEG lewat HTTP lokal (port 8080) agar bisa dibuka dari browser PC.
 */
class MirrorService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "mp_result_code"
        const val EXTRA_DATA = "mp_data"
        private const val NOTIF_ID = 4201
        private const val CHANNEL_ID = "mora_mirror"
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var serverSocket: ServerSocket? = null
    @Volatile private var lastFrameAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (resultCode == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundWithType()

        val manager = getSystemService(MediaProjectionManager::class.java)
        val proj = manager.getMediaProjection(resultCode, data)
        if (proj == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = proj
        // Wajib di Android 14+: callback harus terdaftar sebelum createVirtualDisplay.
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, Handler(mainLooper))

        startCapture(proj)
        startHttpServer()
        MirrorState.running = true
        return START_NOT_STICKY
    }

    private fun startForegroundWithType() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Mirror Layar", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Mirror Layar aktif")
            .setContentText("Layar disiarkan ke jaringan lokal (port ${MirrorState.port})")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startCapture(proj: MediaProjection) {
        val wm = getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = wm.currentWindowMetrics.bounds
            metrics.widthPixels = bounds.width()
            metrics.heightPixels = bounds.height()
            metrics.densityDpi = resources.displayMetrics.densityDpi
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
        }
        val width = metrics.widthPixels.coerceAtLeast(2)
        val height = metrics.heightPixels.coerceAtLeast(2)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        val ht = HandlerThread("mora-mirror-capture")
        ht.start()
        captureThread = ht
        reader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (e: Exception) {
                null
            } ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastFrameAt < 66) return@setOnImageAvailableListener
                lastFrameAt = now
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val bmpWidth = width + rowPadding / pixelStride
                var bitmap = Bitmap.createBitmap(bmpWidth, height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(buffer)
                if (bmpWidth != width) {
                    val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                    bitmap.recycle()
                    bitmap = cropped
                }
                val outBmp = if (width > 720) {
                    val scaled = Bitmap.createScaledBitmap(bitmap, 720, height * 720 / width, true)
                    bitmap.recycle()
                    scaled
                } else {
                    bitmap
                }
                val baos = ByteArrayOutputStream()
                outBmp.compress(Bitmap.CompressFormat.JPEG, 70, baos)
                outBmp.recycle()
                MirrorState.latestFrame = baos.toByteArray()
                MirrorState.frameSeq++
            } catch (e: Exception) {
                // Abaikan frame yang rusak; frame berikutnya akan menggantikannya.
            } finally {
                image.close()
            }
        }, Handler(ht.looper))

        virtualDisplay = proj.createVirtualDisplay(
            "MoraMirror",
            width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, null
        )
    }

    private fun startHttpServer() {
        thread(name = "mora-mirror-http") {
            try {
                val server = ServerSocket(MirrorState.port)
                serverSocket = server
                while (MirrorState.running || !server.isClosed) {
                    val socket = try {
                        server.accept()
                    } catch (e: Exception) {
                        break
                    }
                    thread { handleClient(socket) }
                }
            } catch (e: Exception) {
                // Port sibuk / server berhenti.
            }
        }
    }

    private fun handleClient(socket: Socket) {
        MirrorState.clients++
        try {
            socket.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            // Habiskan header permintaan.
            var line = reader.readLine()
            while (!line.isNullOrEmpty()) {
                line = reader.readLine()
            }
            val path = requestLine.split(" ").getOrNull(1) ?: "/"
            val out = socket.getOutputStream()
            when {
                path.startsWith("/stream") -> {
                    out.write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Type: multipart/x-mixed-replace; boundary=moraframe\r\n" +
                            "Cache-Control: no-cache\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    out.flush()
                    var lastSeq = -1L
                    while (MirrorState.running) {
                        val seq = MirrorState.frameSeq
                        val frame = MirrorState.latestFrame
                        if (frame != null && seq != lastSeq) {
                            out.write(
                                ("--moraframe\r\nContent-Type: image/jpeg\r\n" +
                                    "Content-Length: ${frame.size}\r\n\r\n").toByteArray()
                            )
                            out.write(frame)
                            out.write("\r\n".toByteArray())
                            out.flush()
                            lastSeq = seq
                        }
                        Thread.sleep(40)
                    }
                }
                path.startsWith("/snapshot") -> {
                    val frame = MirrorState.latestFrame
                    if (frame != null) {
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\n" +
                                "Content-Length: ${frame.size}\r\nConnection: close\r\n\r\n").toByteArray()
                        )
                        out.write(frame)
                    } else {
                        out.write("HTTP/1.1 503 Service Unavailable\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                    out.flush()
                }
                else -> {
                    val html = INDEX_HTML.toByteArray()
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${html.size}\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    out.write(html)
                    out.flush()
                }
            }
        } catch (e: Exception) {
            // Klien terputus / permintaan tidak valid.
        } finally {
            MirrorState.clients--
            try {
                socket.close()
            } catch (e: Exception) {
                // abaikan
            }
        }
    }

    override fun onDestroy() {
        MirrorState.running = false
        MirrorState.latestFrame = null
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // abaikan
        }
        serverSocket = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        try {
            projection?.stop()
        } catch (e: Exception) {
            // abaikan
        }
        projection = null
        super.onDestroy()
    }
}

private const val INDEX_HTML = """<!DOCTYPE html>
<html lang="id"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Mora Shield — Mirror Layar</title>
<style>
body{margin:0;background:#0b100e;color:#e1eae3;font-family:system-ui,sans-serif;text-align:center}
img{max-width:100vw;max-height:100vh;object-fit:contain}
p{padding:8px;font-size:14px;opacity:.8}
</style></head><body>
<img id="s" src="/stream" alt="Mirror layar">
<p>Mora Shield — Mirror Layar (hanya lihat, tanpa kontrol)</p>
<script>
var img=document.getElementById('s');
img.onerror=function(){setTimeout(function(){img.src='/stream?t='+Date.now();},1000);};
</script>
</body></html>"""
