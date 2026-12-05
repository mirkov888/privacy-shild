package com.mora.shield

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.concurrent.thread
import kotlin.random.Random

// =====================================================
// Pemutar Musik Lokal (rute 40) — mesin pemutar.
// Memindai folder musik lewat root, memutar dengan
// MediaPlayer, EQ 5-band bawaan (Equalizer) + tautan
// ke EQ Mora Audio. Pemutaran latar via MusicService.
// =====================================================

data class Song(
    val path: String,
    var title: String,
    var artist: String,
    var durationMs: Long
)

object MusicEngine {
    val songs = mutableStateListOf<Song>()
    var currentIndex by mutableStateOf(-1)
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableStateOf(0L)
    var durationMs by mutableStateOf(0L)
    var shuffle by mutableStateOf(false)
    var repeatMode by mutableStateOf(1) // 0 mati, 1 semua, 2 satu lagu
    var scanning by mutableStateOf(false)
    var statusLine by mutableStateOf("")

    var onStateChanged: (() -> Unit)? = null

    private var player: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var appCtx: Context? = null
    private var focusRequest: AudioFocusRequest? = null
    private var wasPlayingBeforeFocusLoss = false
    @Volatile private var progressGen = 0

    val currentSong: Song? get() = songs.getOrNull(currentIndex)

    fun init(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
    }

    fun scan() {
        if (scanning) return
        scanning = true
        statusLine = "Memindai folder musik…"
        thread {
            val script = "find /sdcard/Music /sdcard/Download /sdcard/Android/media -type f " +
                "\\( -iname '*.mp3' -o -iname '*.flac' -o -iname '*.m4a' -o -iname '*.ogg' " +
                "-o -iname '*.wav' -o -iname '*.opus' -o -iname '*.aac' \\) 2>/dev/null | sort | head -500"
            val out = Root.sh(script).out
            val found = out.lines().filter { it.isNotBlank() }.map { path ->
                Song(path, File(path).nameWithoutExtension, "", 0L)
            }
            songs.clear()
            songs.addAll(found)
            statusLine = "${found.size} lagu ditemukan. Membaca metadata…"
            // Perkaya metadata di latar
            val enriched = found.map { song ->
                try {
                    val r = MediaMetadataRetriever()
                    r.setDataSource(song.path)
                    val title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    val artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    r.release()
                    Song(song.path, title?.takeIf { it.isNotBlank() } ?: song.title, artist ?: "", dur)
                } catch (_: Exception) {
                    song
                }
            }
            songs.clear()
            songs.addAll(enriched)
            statusLine = "${enriched.size} lagu siap diputar."
            scanning = false
        }
    }

    private fun ensurePlayer(): MediaPlayer {
        val existing = player
        if (existing != null) return existing
        val mp = MediaPlayer()
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        mp.setOnCompletionListener {
            when (repeatMode) {
                2 -> playIndex(currentIndex)
                1 -> next(auto = true)
                else -> {
                    if (currentIndex < songs.lastIndex) next(auto = true) else stopPlayback()
                }
            }
        }
        player = mp
        return mp
    }

    private fun setupEqualizer(context: Context) {
        val mp = player ?: return
        try {
            equalizer?.release()
            val eq = Equalizer(0, mp.audioSessionId)
            eq.enabled = true
            equalizer = eq
            val prefs = context.getSharedPreferences("mora_music_eq", Context.MODE_PRIVATE)
            val preset = prefs.getInt("preset", -1)
            if (preset >= 0 && preset < eq.numberOfPresets) {
                eq.usePreset(preset.toShort())
            } else {
                for (band in 0 until eq.numberOfBands) {
                    val level = prefs.getInt("band_$band", Int.MIN_VALUE)
                    if (level != Int.MIN_VALUE) eq.setBandLevel(band.toShort(), level.toShort())
                }
            }
        } catch (_: Exception) {
        }
    }

    fun equalizerInfo(): Pair<Int, ShortArray>? {
        val eq = equalizer ?: return null
        return try {
            eq.numberOfBands.toInt() to eq.bandLevelRange
        } catch (_: Exception) {
            null
        }
    }

    fun bandLevel(band: Int): Int = try {
        equalizer?.getBandLevel(band.toShort())?.toInt() ?: 0
    } catch (_: Exception) {
        0
    }

    fun setBandLevel(context: Context, band: Int, level: Int) {
        try {
            equalizer?.setBandLevel(band.toShort(), level.toShort())
            context.getSharedPreferences("mora_music_eq", Context.MODE_PRIVATE)
                .edit().putInt("band_$band", level).putInt("preset", -1).apply()
        } catch (_: Exception) {
        }
    }

    fun presetNames(): List<String> {
        val eq = equalizer ?: return emptyList()
        return try {
            (0 until eq.numberOfPresets).map { eq.getPresetName(it.toShort()) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun usePreset(context: Context, index: Int) {
        try {
            equalizer?.usePreset(index.toShort())
            context.getSharedPreferences("mora_music_eq", Context.MODE_PRIVATE)
                .edit().putInt("preset", index).apply()
        } catch (_: Exception) {
        }
    }

    private fun requestFocus(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        if (isPlaying) {
                            wasPlayingBeforeFocusLoss = true
                            pause()
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        if (wasPlayingBeforeFocusLoss) {
                            wasPlayingBeforeFocusLoss = false
                            resume()
                        }
                    }
                }
            }
            .build()
        focusRequest = req
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun playIndex(index: Int) {
        val context = appCtx ?: return
        val song = songs.getOrNull(index) ?: return
        currentIndex = index
        thread {
            try {
                val mp = ensurePlayer()
                mp.reset()
                mp.setDataSource(song.path)
                mp.prepare()
                durationMs = mp.duration.toLong()
                setupEqualizer(context)
                requestFocus(context)
                mp.start()
                isPlaying = true
                startProgressLoop()
                startService(context)
                onStateChanged?.invoke()
            } catch (e: Exception) {
                statusLine = "Gagal memutar: ${e.message}"
                isPlaying = false
            }
        }
    }

    private fun startProgressLoop() {
        val gen = ++progressGen
        thread {
            while (gen == progressGen) {
                try {
                    player?.let { if (it.isPlaying) positionMs = it.currentPosition.toLong() }
                } catch (_: Exception) {
                }
                Thread.sleep(500)
            }
        }
    }

    fun pause() {
        try {
            player?.pause()
        } catch (_: Exception) {
        }
        isPlaying = false
        onStateChanged?.invoke()
    }

    fun resume() {
        val context = appCtx ?: return
        try {
            requestFocus(context)
            player?.start()
            isPlaying = true
            startProgressLoop()
            startService(context)
        } catch (_: Exception) {
        }
        onStateChanged?.invoke()
    }

    fun toggle() {
        if (isPlaying) pause() else if (currentIndex >= 0) resume() else if (songs.isNotEmpty()) playIndex(0)
    }

    fun next(auto: Boolean = false) {
        if (songs.isEmpty()) return
        val nextIndex = if (shuffle && songs.size > 1) {
            var r = Random.nextInt(songs.size)
            if (r == currentIndex) r = (r + 1) % songs.size
            r
        } else {
            (currentIndex + 1) % songs.size
        }
        playIndex(nextIndex)
    }

    fun previous() {
        if (songs.isEmpty()) return
        val prevIndex = if (currentIndex <= 0) songs.lastIndex else currentIndex - 1
        playIndex(prevIndex)
    }

    fun seekTo(ms: Long) {
        try {
            player?.seekTo(ms.toInt())
            positionMs = ms
        } catch (_: Exception) {
        }
    }

    fun stopPlayback() {
        progressGen++
        try {
            player?.stop()
            player?.reset()
        } catch (_: Exception) {
        }
        isPlaying = false
        positionMs = 0L
        val context = appCtx
        if (context != null) {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                context.stopService(Intent(context, MusicService::class.java))
            } catch (_: Exception) {
            }
        }
        onStateChanged?.invoke()
    }

    private fun startService(context: Context) {
        try {
            context.startForegroundService(Intent(context, MusicService::class.java))
        } catch (_: Exception) {
        }
    }
}
