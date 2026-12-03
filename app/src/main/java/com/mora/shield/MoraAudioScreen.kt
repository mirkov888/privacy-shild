package com.mora.shield

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.io.File
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.audiofx.Visualizer
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow

/**
 * Layar Mora Audio: port aplikasi Mora Audio v2.2.0 ke dalam Mora Shield.
 * Mengendalikan modul Mora Audio Suite lewat script ctl yang sama dengan WebUI modul.
 */
@Composable
fun MoraAudioScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(0) } // 0 Beranda, 1 Suara, 2 Tuning, 3 Sistem
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var values by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var usbPeriod by remember { mutableStateOf("auto") }
    var busy by remember { mutableStateOf(false) }

    var audioServer by remember { mutableStateOf("-") }
    var audioOutput by remember { mutableStateOf("-") }

    var autoeqIndex by remember { mutableStateOf(0) }
    var autoeqActive by remember { mutableStateOf("") }
    var abOn by remember { mutableStateOf(false) }

    var routeEnabled by remember { mutableStateOf(false) }
    var routeCurrent by remember { mutableStateOf("-") }
    var routeModes by remember { mutableStateOf(List(4) { "off" }) }
    var btCurrent by remember { mutableStateOf("-") }
    var btCodecIndex by remember { mutableStateOf(0) }
    var btQualIndex by remember { mutableStateOf(0) }
    var convFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var convSelected by remember { mutableStateOf("") }
    var convError by remember { mutableStateOf<String?>(null) }

    val irsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "imported.irs"
                        var safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        if (!safeName.endsWith(".irs", ignoreCase = true)) safeName += ".irs"
                        val target = File(context.cacheDir, safeName)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException("Tidak bisa membaca file")
                        target
                    }.getOrNull()
                }
                if (copied == null) {
                    Store.message = "Gagal membaca file IRS"
                } else {
                    val r = withContext(Dispatchers.IO) {
                        MoraAudioCtl.module("convolver_ctl.sh", "import " + copied.absolutePath)
                    }
                    val ok = MoraAudioCtl.success(r) || MoraAudioCtl.lastJson(r.out)?.has("files") == true
                    Store.message = if (ok) "IRS ${copied.name} diimpor" else "Gagal mengimpor IRS"
                    if (ok) {
                        val conv = withContext(Dispatchers.IO) { convolverList() }
                        convFiles = conv.first
                        convSelected = conv.second
                        convError = conv.third
                    }
                }
            }
        }
    }

    var logText by remember { mutableStateOf("Ketuk Lihat log untuk membaca log module.") }
    var confirmBackup by remember { mutableStateOf<String?>(null) } // "export" / "import"

    // Sedang diputar
    var nowTitle by remember { mutableStateOf("Belum ada media aktif") }
    var nowArtist by remember { mutableStateOf("Putar musik atau video di aplikasi mana pun") }
    var nowState by remember { mutableStateOf("Status: menunggu") }
    var nowOutput by remember { mutableStateOf("Output: -") }
    var nowQuality by remember { mutableStateOf("Kualitas output: membaca data...") }
    var mediaPermissionNeeded by remember { mutableStateOf(false) }

    // Statistik dengar sesi ini (dihitung selama layar terbuka)
    var listenSeconds by remember { mutableStateOf(0) }
    var trackCount by remember { mutableStateOf(0) }
    var recentTracks by remember { mutableStateOf<List<String>>(emptyList()) }

    // Statistik dengar total (persisten antar-sesi)
    var totalListenSeconds by remember { mutableStateOf(loadAudioStats(context).first) }
    var totalTrackCount by remember { mutableStateOf(loadAudioStats(context).second) }
    var allRecentTracks by remember { mutableStateOf(loadAudioStats(context).third) }

    // EQ RySound yang sedang aktif (dibaca dari settings.json)
    var liveEq by remember { mutableStateOf<List<Float>>(emptyList()) }
    var liveEqPreamp by remember { mutableStateOf(0f) }
    var liveEqEnabled by remember { mutableStateOf(false) }
    var liveEqError by remember { mutableStateOf<String?>(null) }

    fun toast(text: String) {
        Store.message = text
    }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { MoraAudioCtl.module("get_audio_status.sh") }
            if (r.ok) {
                Store.audioInstalled = true
                val j = MoraAudioCtl.lastJson(r.out)
                if (j != null) {
                    status = j
                    statusError = null
                    val map = mutableMapOf<String, Int>()
                    ALL_CTLS.forEach { map[it.field] = j.optInt(it.field) }
                    values = map
                    usbPeriod = j.optString("cfg_usb_period", "auto")
                } else {
                    statusError = "Status tidak terbaca"
                }
            } else {
                statusError = r.out.ifEmpty { "Akses root ditolak atau module belum terpasang" }
            }
            // Statistik audioserver + output
            val dump = withContext(Dispatchers.IO) { Root.sh("dumpsys media.audio_flinger 2>/dev/null").out }
            audioServer = if (dump.isEmpty()) "Tidak tersedia" else "Data tersedia"
            val m = Regex("(?im)^.*(?:sample rate|sampling rate|output device|device:|active tracks?).*$").find(dump)
            audioOutput = m?.value?.trim()?.let { if (it.length > 70) it.substring(0, 67) + "..." else it } ?: "Tidak terdeteksi"
            // Profil per output + codec Bluetooth
            val rr = withContext(Dispatchers.IO) { MoraAudioCtl.module("route_ctl.sh", "get") }
            MoraAudioCtl.lastJson(rr.out)?.let { j ->
                routeCurrent = j.optString("current", "-")
                routeEnabled = j.optInt("enabled") == 1
                routeModes = MoraAudioCtl.ROUTES.map { j.optString(it, "off") }
            }
            val bb = withContext(Dispatchers.IO) { MoraAudioCtl.module("btcodec_ctl.sh", "get") }
            MoraAudioCtl.lastJson(bb.out)?.let { j ->
                btCurrent = j.optString("codec", "-") + " · " + j.optString("quality", "-")
            }
            // Convolver
            val conv = withContext(Dispatchers.IO) { convolverList() }
            convFiles = conv.first
            convSelected = conv.second
            convError = conv.third
            busy = false
        }
    }

    fun sendCfg(ctl: MoraAudioCtl.Ctl, value: Int) {
        values = values + (ctl.field to value)
        scope.launch {
            val ok = withContext(Dispatchers.IO) { MoraAudioCtl.sendConfig(ctl.key, value.toString()) }
            toast(if (ok) "Tersimpan" else "Gagal menyimpan ${ctl.key}")
        }
    }

    fun setMode(idx: Int) {
        toast("Menerapkan mode ${MoraAudioCtl.MODE_TITLES[idx]}...")
        scope.launch {
            val r = withContext(Dispatchers.IO) { MoraAudioCtl.module("set_audio_mode.sh", MoraAudioCtl.MODES[idx]) }
            toast(if (MoraAudioCtl.success(r)) "Mode ${MoraAudioCtl.MODE_TITLES[idx]} aktif" else "Gagal mengganti mode")
            refresh()
        }
    }

    fun fixDriver() {
        toast("Memperbaiki driver...")
        scope.launch {
            val r = withContext(Dispatchers.IO) { MoraAudioCtl.module("viper_fix.sh", "fix") }
            val j = MoraAudioCtl.lastJson(r.out)
            val ok = j?.optString("after") == "ok"
            val hint = j?.optString("hint") ?: ""
            toast(if (ok) "Driver aktif" else hint.ifEmpty { "Perbaikan gagal" })
            refresh()
        }
    }

    fun showOptionalOutput(script: String, args: String, title: String) {
        logText = "Memeriksa $title..."
        tab = 3
        scope.launch {
            val r = withContext(Dispatchers.IO) { MoraAudioCtl.module(script, args) }
            logText = if (r.ok) {
                r.out.ifEmpty { "Tidak ada data." }
            } else {
                "Fitur $title belum tersedia atau gagal. Pastikan modul terbaru terpasang.\n" + r.out
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    // Polling "Sedang diputar" tiap 1 detik selama layar tampil.
    LaunchedEffect(Unit) {
        var tick = 0
        var lastTrackKey = ""
        while (true) {
            tick++
            try {
                val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val sessions = manager.getActiveSessions(ComponentName(context, MoraMediaListener::class.java))
                var selected = sessions.firstOrNull {
                    val s = it.playbackState?.state
                    s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
                } ?: sessions.firstOrNull { it.metadata != null }
                if (selected == null) {
                    nowTitle = "Tidak ada media aktif"
                    nowArtist = "Putar musik/video untuk melihat status di sini"
                    nowState = "Status: idle"
                } else {
                    val md = selected.metadata
                    var title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
                    var artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
                    val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM)
                    if (title.isBlank()) title = selected.packageName
                    if (artist.isBlank()) artist = album ?: selected.packageName
                    nowTitle = title
                    nowArtist = artist
                    val st = selected.playbackState?.state ?: PlaybackState.STATE_NONE
                    val label = when (st) {
                        PlaybackState.STATE_PLAYING -> "SEDANG DIPUTAR"
                        PlaybackState.STATE_PAUSED -> "PAUSED"
                        PlaybackState.STATE_BUFFERING -> "BUFFERING"
                        else -> "MEDIA AKTIF"
                    }
                    nowState = "Status: $label  •  ${selected.packageName}"
                    // Statistik sesi: hitung detik dengar + lagu yang berganti.
                    if (st == PlaybackState.STATE_PLAYING) {
                        listenSeconds++
                        totalListenSeconds++
                        if (tick % 15 == 0) {
                            saveAudioStats(context, totalListenSeconds, totalTrackCount, allRecentTracks)
                        }
                    }
                    val trackKey = "$title|$artist"
                    if (trackKey != lastTrackKey && title != selected.packageName) {
                        lastTrackKey = trackKey
                        trackCount++
                        totalTrackCount++
                        recentTracks = (listOf("$title — $artist") + recentTracks).take(5)
                        allRecentTracks = (listOf("$title — $artist") + allRecentTracks).take(10)
                        saveAudioStats(context, totalListenSeconds, totalTrackCount, allRecentTracks)
                    }
                }
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val names = devices.take(2).map { it.productName.toString() }
                nowOutput = "Output: " + (if (names.isEmpty()) "tidak terdeteksi" else names.joinToString(", ")) +
                    "  •  Player aktif: " + audio.activePlaybackConfigurations.size
                mediaPermissionNeeded = !isMediaListenerEnabled(context)
                if (tick % 3 == 0) {
                    nowQuality = withContext(Dispatchers.IO) { readAudioQuality(devices) }
                }
            } catch (e: SecurityException) {
                nowTitle = "Izin akses media belum aktif"
                nowArtist = "Aktifkan akses notifikasi/media agar aplikasi pemutar terdeteksi"
                mediaPermissionNeeded = true
            } catch (e: Exception) {
                nowState = "Status media tidak tersedia"
            }
            delay(1000)
        }
    }

    // Baca EQ RySound yang sedang aktif dari settings.json selama tab Suara terbuka.
    LaunchedEffect(tab) {
        if (tab != 1) return@LaunchedEffect
        while (true) {
            val result = withContext(Dispatchers.IO) { readLiveEq() }
            liveEq = result.first
            liveEqPreamp = result.second
            liveEqEnabled = result.third
            liveEqError = if (result.first.isEmpty()) "settings.json RySound tidak terbaca (modul belum terpasang?)" else null
            delay(5000)
        }
    }

    if (!Store.audioInstalled) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Mora Audio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            LockedModuleCard(
                moduleName = "Mora Audio Suite",
                onOpenManager = { Store.requestedTab = 20 },
                onRetry = { Store.refresh(context); refresh() }
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Mora Audio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Dengar lebih jernih, tonton lebih hidup — mengendalikan modul Mora Audio Suite.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Beranda", "Suara", "Tuning", "Sistem").forEachIndexed { index, label ->
                    if (tab == index) {
                        Button(onClick = { tab = index }, modifier = Modifier.weight(1f)) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { tab = index }, modifier = Modifier.weight(1f)) { Text(label) }
                    }
                }
            }
        }

        when (tab) {
            0 -> {
                item {
                    MoraCard {
                        val j = status
                        when {
                            statusError != null && j == null -> {
                                Text("Tidak terhubung", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                Text(statusError ?: "", style = MaterialTheme.typography.bodyMedium)
                            }
                            j == null -> Text("Memeriksa driver...", style = MaterialTheme.typography.titleMedium)
                            else -> {
                                val loaded = j.optInt("viper_loaded") == 1
                                val reg = j.optInt("viper_registered") == 1
                                Text(
                                    when {
                                        loaded -> "Driver aktif"
                                        reg -> "Terdaftar, belum dimuat"
                                        else -> "Driver belum aktif"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (loaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                                Text(
                                    if (loaded) "Buka ViPER4Android lalu putar musik. Driver Status seharusnya Normal."
                                    else MoraAudioCtl.reasonText(j.optString("viper_reason", ""))
                                        .ifEmpty { "Tekan Perbaiki driver, lalu putar audio." },
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (!loaded) {
                                    Button(onClick = { fixDriver() }, enabled = !busy) { Text("Perbaiki driver") }
                                }
                            }
                        }
                    }
                }
                item { SectionHeader("Mode dengar") }
                MoraAudioCtl.MODES.forEachIndexed { idx, mode ->
                    item(key = "mode-$mode") {
                        val active = status?.optString("mode") == mode
                        MoraCard(onClick = { setMode(idx) }, accent = active) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(MoraAudioCtl.MODE_TITLES[idx], style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(MoraAudioCtl.MODE_DESC[idx], style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (active) StatusChip("Aktif")
                            }
                        }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Ringkasan")
                        val j = status
                        InfoList(listOf(
                            "Module" to ("v" + (j?.optString("version") ?: "-")),
                            "Android" to ((j?.optString("android") ?: "-") + "  " + (j?.optString("device") ?: "")),
                            "RySound" to (j?.optString("rys_mode", "-") ?: "-"),
                            "BassBoost" to if (j?.optInt("bb_installed") == 1) "Terpasang" else "Belum terpasang",
                            "ViPER driver" to when {
                                j?.optInt("viper_loaded") == 1 -> "Loaded"
                                j?.optInt("viper_registered") == 1 -> "Registered"
                                else -> "Tidak aktif"
                            },
                            "Mode aktif" to (j?.optString("mode", "-") ?: "-"),
                            "Audio server" to audioServer,
                            "Audio output" to audioOutput
                        ))
                        Button(onClick = { refresh() }, enabled = !busy) { Text("Perbarui statistik") }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Sedang diputar")
                        Text(nowTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(nowArtist, style = MaterialTheme.typography.bodyMedium)
                        Text(nowState, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Text(nowOutput, style = MaterialTheme.typography.bodySmall)
                        Text(nowQuality, style = MaterialTheme.typography.bodySmall)
                        if (mediaPermissionNeeded) {
                            Button(onClick = {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }) { Text("Aktifkan akses media") }
                        }
                    }
                }
                item { SpectrumCard() }
                item {
                    MoraCard {
                        SectionHeader("Statistik dengar")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatTile("Total waktu dengar", formatDuration(totalListenSeconds.toInt()), Modifier.weight(1f))
                            StatTile("Total lagu", totalTrackCount.toString(), Modifier.weight(1f))
                        }
                        Text(
                            "Sesi ini: " + formatDuration(listenSeconds) + " · " + trackCount + " lagu",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (allRecentTracks.isNotEmpty()) {
                            Text("Terakhir diputar:", style = MaterialTheme.typography.labelLarge)
                            allRecentTracks.take(5).forEach { track ->
                                Text("• $track", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text("Total tersimpan di aplikasi dan terakumulasi tiap layar ini terbuka saat musik diputar.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            1 -> {
                item {
                    MoraCard {
                        SectionHeader("EQ aktif saat ini (RySound)")
                        when {
                            liveEqError != null -> Text(
                                liveEqError ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            liveEq.isEmpty() -> Text(
                                "Membaca settings.json...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            else -> {
                                EqCurveValues(
                                    liveEq,
                                    listOf("31", "47", "62", "94", "125", "188", "250", "375", "500", "750",
                                        "1k", "1.5k", "2k", "3k", "4k", "6k", "8k", "12k", "16k", "20k")
                                )
                                Text(
                                    "Status: " + (if (liveEqEnabled) "aktif" else "nonaktif") +
                                        "  •  Preamp: $liveEqPreamp dB  •  diperbarui tiap 5 detik",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Bass Boost", "Bass dan loudness bekerja di semua aplikasi")
                        CtlToggle(CTL_BB_BASS, values) { sendCfg(CTL_BB_BASS, it) }
                        CtlSlider(CTL_BB_STRENGTH, 1000, values) { sendCfg(CTL_BB_STRENGTH, it) }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Pita rendah")
                        CtlToggle(CTL_BB_DP, values) { sendCfg(CTL_BB_DP, it) }
                        CtlSlider(CTL_BB_GAIN, 15, values) { sendCfg(CTL_BB_GAIN, it) }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Loudness")
                        CtlToggle(CTL_BB_LOUDNESS, values) { sendCfg(CTL_BB_LOUDNESS, it) }
                        CtlSlider(CTL_BB_TARGET, 1000, values) { sendCfg(CTL_BB_TARGET, it) }
                        Text("Perubahan langsung terdengar. Jika tidak ada efek, restart sekali setelah memasang module.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("AutoEQ (koreksi headphone)")
                        AudioDropdown(
                            label = "Model headphone",
                            options = MoraAudioCtl.AUTOEQ.map { it.first },
                            selectedIndex = autoeqIndex,
                            onSelect = { autoeqIndex = it }
                        )
                        EqCurve(MoraAudioCtl.AUTOEQ[autoeqIndex].third)
                        Text(
                            "Preamp: ${MoraAudioCtl.AUTOEQ[autoeqIndex].second} dB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (autoeqActive.isNotBlank()) {
                            Text(autoeqActive, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = {
                            val (name, preamp, bands) = MoraAudioCtl.AUTOEQ[autoeqIndex]
                            val vals = MoraAudioCtl.interp20(bands)
                            val safe = name.replace(Regex("[^A-Za-z0-9_.-]"), "_")
                            toast("Menerapkan AutoEQ $name...")
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    MoraAudioCtl.module("autoeq_ctl.sh", "apply $preamp $vals $safe")
                                }
                                val ok = MoraAudioCtl.success(r)
                                toast(if (ok) "AutoEQ $name aktif" else "Gagal menerapkan AutoEQ")
                                if (ok) autoeqActive = "Aktif: $name"
                            }
                        }, enabled = !busy) { Text("Terapkan ke RySound") }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { MoraAudioCtl.module("autoeq_ctl.sh", "off") }
                                val ok = MoraAudioCtl.success(r)
                                toast(if (ok) "AutoEQ dimatikan, EQ dipulihkan" else "Gagal mematikan AutoEQ")
                                if (ok) autoeqActive = ""
                            }
                        }, enabled = !busy) { Text("Matikan AutoEQ") }
                        Text("Nilai awal target Harman-ish; sesuaikan dengan telinga. Menulis EQ 20-band RySound langsung.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("A/B Compare")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Bypass (suara mentah)", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(checked = abOn, onCheckedChange = { on ->
                                abOn = on
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        MoraAudioCtl.module("ab_ctl.sh", if (on) "on" else "off")
                                    }
                                    toast(
                                        if (MoraAudioCtl.success(r)) {
                                            if (on) "Bypass aktif (suara mentah)" else "Bypass dimatikan"
                                        } else "Gagal mengubah A/B"
                                    )
                                }
                            })
                        }
                        Text("Matikan sementara RySound & BassBoost. ViPER tetap seperti di aplikasinya.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            2 -> {
                item {
                    MoraCard {
                        SectionHeader("Volume")
                        CtlToggle(CTL_VOLSTEPS, values) { sendCfg(CTL_VOLSTEPS, it) }
                        CtlToggle(CTL_SAFEVOL, values) { sendCfg(CTL_SAFEVOL, it) }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Efek")
                        CtlToggle(CTL_SPATIALIZER, values) { sendCfg(CTL_SPATIALIZER, it) }
                        CtlToggle(CTL_VOLLISTENER, values) { sendCfg(CTL_VOLLISTENER, it) }
                        CtlToggle(CTL_RYSOUND, values) { sendCfg(CTL_RYSOUND, it) }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Profil Yayang")
                        CtlToggle(CTL_YAYANG_SONY, values) { sendCfg(CTL_YAYANG_SONY, it) }
                        CtlToggle(CTL_YAYANG_V2, values) { sendCfg(CTL_YAYANG_V2, it) }
                        CtlSlider(CTL_YAYANG_SPK, 10, values) { sendCfg(CTL_YAYANG_SPK, it) }
                        CtlSlider(CTL_YAYANG_HP, 10, values) { sendCfg(CTL_YAYANG_HP, it) }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Effect Hub & USB")
                        CtlToggle(CTL_FXHUB, values) { sendCfg(CTL_FXHUB, it) }
                        CtlToggle(CTL_FXPATH, values) { sendCfg(CTL_FXPATH, it) }
                        AudioDropdown(
                            label = "Periode USB DAC (µs, Otomatis = auto)",
                            options = MoraAudioCtl.USB_PERIODS.map { if (it == "auto") "Otomatis" else it },
                            selectedIndex = MoraAudioCtl.USB_PERIODS.indexOf(usbPeriod).coerceAtLeast(0),
                            onSelect = { idx ->
                                val value = MoraAudioCtl.USB_PERIODS[idx]
                                usbPeriod = value
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { MoraAudioCtl.sendConfig("USB_PERIOD", value) }
                                    toast(if (ok) "Tersimpan" else "Gagal menyimpan USB_PERIOD")
                                }
                            }
                        )
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Profil per output")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Ganti mode per output", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(checked = routeEnabled, onCheckedChange = { on ->
                                routeEnabled = on
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        MoraAudioCtl.module("route_ctl.sh", "enable " + if (on) "1" else "0")
                                    }
                                    toast(
                                        if (MoraAudioCtl.success(r)) {
                                            if (on) "Profil per output aktif" else "Profil per output mati"
                                        } else "Gagal mengubah profil per output"
                                    )
                                }
                            })
                        }
                        Text("Output aktif: $routeCurrent", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        MoraAudioCtl.ROUTES.forEachIndexed { ri, route ->
                            val modeOptions = listOf("Tidak diubah", "Musik Hi-Res", "Film", "Hemat Daya")
                            val current = routeModes.getOrNull(ri) ?: "off"
                            val selected = MoraAudioCtl.MODES.indexOf(current).let { if (it < 0) 0 else it + 1 }
                            AudioDropdown(
                                label = MoraAudioCtl.ROUTE_TITLES[ri],
                                options = modeOptions,
                                selectedIndex = selected,
                                onSelect = { pos ->
                                    val mode = if (pos == 0) "off" else MoraAudioCtl.MODES[pos - 1]
                                    routeModes = routeModes.toMutableList().also { it[ri] = mode }
                                    scope.launch {
                                        val r = withContext(Dispatchers.IO) {
                                            MoraAudioCtl.module("route_ctl.sh", "set $route $mode")
                                        }
                                        toast(if (MoraAudioCtl.success(r)) "Profil $route disimpan" else "Gagal menyimpan profil")
                                    }
                                }
                            )
                        }
                        Text("Berpindah tanpa restart audio (jeda 20 detik).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Codec Bluetooth")
                        Text("Codec saat ini: $btCurrent", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AudioDropdown(
                            label = "Codec",
                            options = MoraAudioCtl.BT_CODEC_LABELS,
                            selectedIndex = btCodecIndex,
                            onSelect = { btCodecIndex = it }
                        )
                        AudioDropdown(
                            label = "Kualitas LDAC",
                            options = MoraAudioCtl.BT_QUAL_LABELS,
                            selectedIndex = btQualIndex,
                            onSelect = { btQualIndex = it }
                        )
                        Button(onClick = {
                            val codec = MoraAudioCtl.BT_CODECS[btCodecIndex]
                            val qual = MoraAudioCtl.BT_QUALS[btQualIndex]
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    MoraAudioCtl.module("btcodec_ctl.sh", "set $codec $qual")
                                }
                                toast(
                                    if (MoraAudioCtl.success(r)) "Preferensi codec disimpan. Sambungkan ulang Bluetooth."
                                    else "Gagal menyimpan codec"
                                )
                            }
                        }, enabled = !busy) { Text("Terapkan codec") }
                        Text("Sambungkan ulang Bluetooth untuk menerapkan. Sebagian ROM hanya menghormati Opsi Pengembang.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Convolver (IRS)")
                        when {
                            convError != null -> Text(
                                convError ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            convFiles.isEmpty() -> Text(
                                "Belum ada file IRS. Impor lewat tombol di bawah.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            else -> convFiles.forEach { file ->
                                val active = file == convSelected
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(enabled = !busy) {
                                            scope.launch {
                                                val r = withContext(Dispatchers.IO) {
                                                    MoraAudioCtl.module("convolver_ctl.sh", "select $file")
                                                }
                                                val ok = MoraAudioCtl.success(r)
                                                toast(if (ok) "IRS $file dipilih" else "Gagal memilih IRS")
                                                if (ok) {
                                                    val conv = withContext(Dispatchers.IO) { convolverList() }
                                                    convFiles = conv.first
                                                    convSelected = conv.second
                                                    convError = conv.third
                                                }
                                            }
                                        }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        if (active) "● " else "○ ",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(file, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium)
                                    if (active) StatusChip("Aktif")
                                    TextButton(onClick = {
                                        scope.launch {
                                            val r = withContext(Dispatchers.IO) {
                                                MoraAudioCtl.module("convolver_ctl.sh", "del $file")
                                            }
                                            val ok = MoraAudioCtl.success(r) || MoraAudioCtl.lastJson(r.out)?.has("files") == true
                                            toast(if (ok) "IRS $file dihapus" else "Gagal menghapus IRS")
                                            if (ok) {
                                                val conv = withContext(Dispatchers.IO) { convolverList() }
                                                convFiles = conv.first
                                                convSelected = conv.second
                                                convError = conv.third
                                            }
                                        }
                                    }, enabled = !busy) { Text("Hapus") }
                                }
                            }
                        }
                        Button(onClick = { irsPicker.launch(arrayOf("*/*")) }, enabled = !busy) {
                            Text("Impor file .irs")
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val conv = withContext(Dispatchers.IO) { convolverList() }
                                convFiles = conv.first
                                convSelected = conv.second
                                convError = conv.third
                            }
                        }, enabled = !busy) { Text("Muat ulang daftar IRS") }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { MoraAudioCtl.module("convolver_ctl.sh", "off") }
                                toast(if (MoraAudioCtl.success(r)) "Convolver dimatikan" else "Gagal mematikan convolver")
                                val conv = withContext(Dispatchers.IO) { convolverList() }
                                convFiles = conv.first
                                convSelected = conv.second
                                convError = conv.third
                            }
                        }, enabled = !busy) { Text("Matikan convolver") }
                        Text("Ketuk file untuk memilih. File terpilih disalin ke folder Kernel ViPER.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Sebagian opsi aktif penuh setelah restart audio atau reboot.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = {
                            toast("Menerapkan...")
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    val a = MoraAudioCtl.module("mora_cfg.sh", "apply")
                                    val b = MoraAudioCtl.module("bass_ctl.sh", "apply")
                                    a.ok && b.ok
                                }
                                toast(if (ok) "Diterapkan" else "Gagal menerapkan")
                                refresh()
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Terapkan sekarang") }
                    }
                }
            }
            else -> {
                item {
                    MoraCard {
                        SectionHeader("Aksi")
                        ActionRow("Perbaiki driver ViPER", "Relabel, daftarkan ulang, restart audio") { fixDriver() }
                        ActionRow("Restart audio", "Mulai ulang audioserver") {
                            toast("Restart audio...")
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { Root.sh("setprop ctl.restart audioserver") }
                                toast(if (r.ok) "Perintah restart audio dikirim" else "Gagal restart audio: akses root ditolak")
                                refresh()
                            }
                        }
                        ActionRow("Muat ulang status", "Baca ulang dari module") { refresh() }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Diagnostik modul v3.4+")
                        ActionRow("Periksa pemasangan", "Root, mount, HAL, ViPER, konflik dan SELinux") {
                            showOptionalOutput("setup_check.sh", "", "cek pemasangan")
                        }
                        ActionRow("Laporan lengkap", "Baca laporan diagnostik tanpa mengubah pengaturan") {
                            showOptionalOutput("report.sh", "", "laporan modul")
                        }
                        ActionRow("Pantau suhu dan baterai", "Baca monitor bawaan modul") {
                            showOptionalOutput("monitor.sh", "", "monitor suhu dan baterai")
                        }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Cadangan pengaturan")
                        ActionRow("Ekspor cadangan", "Simpan konfigurasi ke Download/mora_backup.tar.gz") { confirmBackup = "export" }
                        ActionRow("Impor cadangan", "Pulihkan dari Download/mora_backup.tar.gz") { confirmBackup = "import" }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Log")
                        SelectionContainer {
                            Text(logText, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                        ActionRow("Lihat log", "40 baris terakhir + diagnosa driver") {
                            logText = "Memuat..."
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    Root.sh(
                                        "tail -n 40 /data/adb/mora_audio_suite.log 2>&1; echo; echo \"SELinux: \$(getenforce 2>&1)\"; " +
                                            MoraAudioCtl.FIND + "sh \"\$d/viper_status.sh\" 2>&1"
                                    )
                                }
                                logText = r.out.ifEmpty { "Log belum ada. Reboot setelah memasang module." }
                            }
                        }
                    }
                }
                item {
                    MoraCard {
                        SectionHeader("Tentang")
                        Text("Mora Audio Suite", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Dibuat oleh Mora & Claude Code. Komponen pihak ketiga tercantum di THIRD_PARTY_NOTICES.md pada module.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (confirmBackup != null) {
        val export = confirmBackup == "export"
        AlertDialog(
            onDismissRequest = { confirmBackup = null },
            title = { Text(if (export) "Ekspor cadangan?" else "Impor cadangan?") },
            text = {
                Text(
                    if (export) "Konfigurasi modul akan disimpan ke /sdcard/Download/mora_backup.tar.gz. File lama dengan nama sama dapat tertimpa."
                    else "Konfigurasi akan dipulihkan dari /sdcard/Download/mora_backup.tar.gz. Pengaturan saat ini akan tertimpa."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val action = confirmBackup
                    confirmBackup = null
                    showOptionalOutput("backup_ctl.sh", action ?: "export", if (export) "ekspor cadangan" else "impor cadangan")
                }) { Text(if (export) "Ekspor" else "Impor") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBackup = null }) { Text("Batal") }
            }
        )
    }
}

// --- Kontrol terikat Ctl ---

private val CTL_BB_BASS = MoraAudioCtl.Ctl("cfg_bb_bass", "BB_BASS", "Bass Boost", 0, 1, "")
private val CTL_BB_STRENGTH = MoraAudioCtl.Ctl("cfg_bb_strength", "BB_STRENGTH", "Kekuatan bass", 0, 50, "")
private val CTL_BB_DP = MoraAudioCtl.Ctl("cfg_bb_dp", "BB_DP", "Dynamics (low band)", 0, 1, "")
private val CTL_BB_GAIN = MoraAudioCtl.Ctl("cfg_bb_gain", "BB_GAIN", "Gain pita rendah", 0, 1, " dB")
private val CTL_BB_LOUDNESS = MoraAudioCtl.Ctl("cfg_bb_loudness", "BB_LOUDNESS", "Loudness Enhancer", 0, 1, "")
private val CTL_BB_TARGET = MoraAudioCtl.Ctl("cfg_bb_target", "BB_TARGET", "Target loudness", 0, 50, " mB")
private val CTL_VOLSTEPS = MoraAudioCtl.Ctl("cfg_volsteps100", "VOLSTEPS100", "Volume 100 langkah", 0, 1, "")
private val CTL_SAFEVOL = MoraAudioCtl.Ctl("cfg_safevol_off", "SAFEVOL_OFF", "Matikan peringatan volume", 0, 1, "")
private val CTL_SPATIALIZER = MoraAudioCtl.Ctl("cfg_spatializer_off", "SPATIALIZER_OFF", "Matikan spatializer", 0, 1, "")
private val CTL_VOLLISTENER = MoraAudioCtl.Ctl("cfg_vollistener_off", "VOLLISTENER_OFF", "Matikan volume listener", 0, 1, "")
private val CTL_RYSOUND = MoraAudioCtl.Ctl("cfg_rysound", "RYSOUND", "Daftarkan efek RySound", 0, 1, "")
private val CTL_YAYANG_SONY = MoraAudioCtl.Ctl("cfg_yayang_sony", "YAYANG_SONY", "Sony+ (ClearAudio, DSEE, LDAC)", 0, 1, "")
private val CTL_YAYANG_V2 = MoraAudioCtl.Ctl("cfg_yayang_v2", "YAYANG_V2", "Speaker V2", 0, 1, "")
private val CTL_YAYANG_SPK = MoraAudioCtl.Ctl("cfg_yayang_spk_gain", "YAYANG_SPK_GAIN", "Gain speaker (kernel)", 0, 1, "")
private val CTL_YAYANG_HP = MoraAudioCtl.Ctl("cfg_yayang_hp_gain", "YAYANG_HP_GAIN", "Gain headphone (kernel)", 0, 1, "")
private val CTL_FXHUB = MoraAudioCtl.Ctl("cfg_fxhub", "FXHUB", "Effect Hub", 0, 1, "")
private val CTL_FXPATH = MoraAudioCtl.Ctl("cfg_fxpath", "FXPATH", "Jalur efek (matikan offload)", 0, 1, "")

private val ALL_CTLS = listOf(
    CTL_BB_BASS, CTL_BB_STRENGTH, CTL_BB_DP, CTL_BB_GAIN, CTL_BB_LOUDNESS, CTL_BB_TARGET,
    CTL_VOLSTEPS, CTL_SAFEVOL, CTL_SPATIALIZER, CTL_VOLLISTENER, CTL_RYSOUND,
    CTL_YAYANG_SONY, CTL_YAYANG_V2, CTL_YAYANG_SPK, CTL_YAYANG_HP, CTL_FXHUB, CTL_FXPATH
)

@Composable
private fun CtlToggle(ctl: MoraAudioCtl.Ctl, values: Map<String, Int>, onSend: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Text(ctl.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(
            checked = (values[ctl.field] ?: 0) == 1,
            onCheckedChange = { onSend(if (it) 1 else 0) }
        )
    }
}

@Composable
private fun CtlSlider(ctl: MoraAudioCtl.Ctl, max: Int, values: Map<String, Int>, onSend: (Int) -> Unit) {
    val current = (values[ctl.field] ?: 0).coerceIn(0, max)
    var local by remember(ctl.field, current) { mutableStateOf(current.toFloat()) }
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(
            "${ctl.label}: ${local.toInt()}${ctl.unit}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Slider(
            value = local,
            onValueChange = { local = it },
            valueRange = 0f..max.toFloat(),
            steps = if (ctl.step > 0) (max / ctl.step - 1).coerceAtLeast(0) else 0,
            onValueChangeFinished = {
                val snapped = (local.toInt() / ctl.step) * ctl.step
                if (snapped != current) onSend(snapped)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioDropdown(label: String, options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = options.getOrElse(selectedIndex) { "" },
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onSelect(index)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// --- Helper non-UI ---

/** Daftar file IRS: Triple(files, selected, error). */
private fun convolverList(): Triple<List<String>, String, String?> {
    val r = MoraAudioCtl.module("convolver_ctl.sh", "list")
    val j = MoraAudioCtl.lastJson(r.out)
    if (j == null) {
        return Triple(emptyList(), "", if (r.ok) r.out else "Daftar IRS belum tersedia (modul v3.7+).")
    }
    val arr = j.optJSONArray("files")
    val files = mutableListOf<String>()
    if (arr != null) {
        for (i in 0 until arr.length()) files.add(arr.optString(i))
    }
    val selected = j.optString("selected", j.optString("active", ""))
    return Triple(files, selected, null)
}

/** Kurva koreksi EQ 10-band untuk pratinjau AutoEQ (rentang -6..+6 dB). */
@Composable
private fun EqCurve(bands: String) {
    val values = remember(bands) {
        bands.trim().split(Regex("\\s+")).map { it.toFloatOrNull() ?: 0f }.let { list ->
            List(10) { list.getOrElse(it) { 0f } }
        }
    }
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val w = size.width
            val h = size.height
            val maxDb = 6f
            fun y(db: Float): Float = h / 2f - (db.coerceIn(-maxDb, maxDb) / maxDb) * (h / 2f - 8f)
            // Garis grid +6 / 0 / -6 dB
            listOf(6f, 0f, -6f).forEach { db ->
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y(db)),
                    end = Offset(w, y(db)),
                    strokeWidth = if (db == 0f) 2f else 1f
                )
            }
            val points = values.mapIndexed { i, v ->
                Offset(x = w * i / 9f, y = y(v))
            }
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val fill = Path().apply {
                moveTo(points.first().x, y(0f))
                points.forEach { lineTo(it.x, it.y) }
                lineTo(points.last().x, y(0f))
                close()
            }
            drawPath(fill, color = lineColor.copy(alpha = 0.22f))
            drawPath(path, color = lineColor, style = Stroke(width = 3f))
            points.forEach { drawCircle(color = lineColor, radius = 4f, center = it) }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k").forEach { label ->
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun isMediaListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    return enabled != null && enabled.contains(context.packageName + "/" + MoraMediaListener::class.java.name)
}

private fun audioEncodingName(encoding: Int): String = when (encoding) {
    AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
    AudioFormat.ENCODING_PCM_8BIT -> "PCM 8-bit"
    AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
    AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
    AudioFormat.ENCODING_AC3 -> "AC3"
    AudioFormat.ENCODING_E_AC3 -> "E-AC3"
    AudioFormat.ENCODING_DTS -> "DTS"
    AudioFormat.ENCODING_DTS_HD -> "DTS-HD"
    AudioFormat.ENCODING_AAC_LC -> "AAC"
    AudioFormat.ENCODING_AAC_HE_V1 -> "AAC-HE"
    AudioFormat.ENCODING_AAC_HE_V2 -> "AAC-HEv2"
    else -> "Encoding $encoding"
}

private fun readAudioQuality(devices: Array<AudioDeviceInfo>): String {
    var capability = "Dukungan perangkat: belum diketahui"
    if (devices.isNotEmpty()) {
        val d = devices[0]
        val b = StringBuilder("Dukungan perangkat: ")
        val rates = d.sampleRates
        val channels = d.channelCounts
        val encodings = d.encodings
        if (rates != null && rates.isNotEmpty()) {
            b.append("hingga ").append(rates.max() / 1000.0).append(" kHz")
        } else b.append("sample rate tidak diekspos")
        if (channels != null && channels.isNotEmpty()) {
            b.append(" • ").append(channels.max()).append(" channel")
        }
        if (encodings != null && encodings.isNotEmpty()) {
            b.append(" • format ")
            for (i in 0 until minOf(4, encodings.size)) {
                if (i > 0) b.append(", ")
                b.append(audioEncodingName(encodings[i]))
            }
        }
        capability = b.toString()
    }
    val dump = Root.sh("dumpsys media.audio_flinger 2>/dev/null").out
    var mixer = "Mixer aktif: tidak dapat dibaca"
    val rate = Regex("(?im)^.*(?:sample rate|sampling rate)\\s*[:=]\\s*(\\d+)\\s*.*$").find(dump)
    if (rate != null) {
        val hz = rate.groupValues[1].toInt()
        mixer = "Mixer aktif: " + if (hz >= 1000) (hz / 1000.0).toString() + " kHz" else "$hz Hz"
    }
    return capability + "\n" + mixer +
        "\nCatatan: kemampuan perangkat bukan bukti kualitas file/stream yang sedang diputar."
}

/** Kurva EQ dari daftar nilai dB (untuk EQ aktif 20-band). */
@Composable
private fun EqCurveValues(values: List<Float>, labels: List<String>) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val w = size.width
            val h = size.height
            val maxDb = 6f
            fun y(db: Float): Float = h / 2f - (db.coerceIn(-maxDb, maxDb) / maxDb) * (h / 2f - 8f)
            listOf(6f, 0f, -6f).forEach { db ->
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y(db)),
                    end = Offset(w, y(db)),
                    strokeWidth = if (db == 0f) 2f else 1f
                )
            }
            if (values.size >= 2) {
                val points = values.mapIndexed { i, v ->
                    Offset(x = w * i / (values.size - 1).toFloat(), y = y(v))
                }
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                val fill = Path().apply {
                    moveTo(points.first().x, y(0f))
                    points.forEach { lineTo(it.x, it.y) }
                    lineTo(points.last().x, y(0f))
                    close()
                }
                drawPath(fill, color = lineColor.copy(alpha = 0.22f))
                drawPath(path, color = lineColor, style = Stroke(width = 3f))
                points.forEach { drawCircle(color = lineColor, radius = 3f, center = it) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { label ->
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Spektrum langsung dari output audio asli (Visualizer sesi 0, data FFT).
 * Butuh izin RECORD_AUDIO. Bar datar = tidak ada audio yang diputar.
 */
@Composable
private fun SpectrumCard() {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    var bars by remember { mutableStateOf(FloatArray(32)) }
    var peaks by remember { mutableStateOf(FloatArray(32)) }
    var peakDb by remember { mutableStateOf(-60f) }
    var vizError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(hasPermission) {
        if (!hasPermission) return@DisposableEffect onDispose { }
        var visualizer: Visualizer? = null
        try {
            visualizer = Visualizer(0).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1]
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft == null || fft.size < 4) return
                        val n = fft.size / 2
                        val mags = FloatArray(n)
                        mags[0] = kotlin.math.abs(fft[0].toInt()).toFloat()
                        for (i in 1 until n) {
                            val re = fft[2 * i].toInt()
                            val im = fft[2 * i + 1].toInt()
                            mags[i] = hypot(re.toFloat(), im.toFloat())
                        }
                        val raw = FloatArray(32)
                        var peak = 0f
                        for (b in 0 until 32) {
                            val start = (n - 1).toDouble().pow(b / 32.0).toInt().coerceAtLeast(1)
                            val end = (n - 1).toDouble().pow((b + 1) / 32.0).toInt().coerceIn(start + 1, n)
                            var m = 0f
                            for (i in start until end) if (mags[i] > m) m = mags[i]
                            val db = 20f * log10(m / 181f + 1e-6f)
                            raw[b] = ((db + 60f) / 60f).coerceIn(0f, 1f)
                            if (m > peak) peak = m
                        }
                        val prevBars = bars
                        val prevPeaks = peaks
                        bars = FloatArray(32) { i -> maxOf(raw[i], prevBars[i] * 0.8f) }
                        peaks = FloatArray(32) { i -> maxOf(raw[i], prevPeaks[i] * 0.97f) }
                        peakDb = 20f * log10(peak / 181f + 1e-6f)
                    }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = true
            }
            vizError = null
        } catch (e: Exception) {
            vizError = "Visualizer tidak tersedia di perangkat ini: " + (e.message ?: e.javaClass.simpleName)
        }
        onDispose {
            try {
                visualizer?.enabled = false
                visualizer?.release()
            } catch (_: Exception) {
            }
        }
    }

    MoraCard {
        SectionHeader("Spektrum langsung")
        when {
            vizError != null -> Text(
                vizError ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            !hasPermission -> {
                Text(
                    "Butuh izin rekam audio untuk membaca spektrum output. Izin ini hanya dipakai untuk FFT, tidak merekam suara.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) }) {
                    Text("Berikan izin")
                }
            }
            else -> {
                val barColor = MaterialTheme.colorScheme.primary
                val peakColor = MaterialTheme.colorScheme.tertiary
                Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                    val w = size.width
                    val h = size.height
                    val slot = w / 32f
                    val barWidth = slot * 0.7f
                    for (i in 0 until 32) {
                        val x = slot * i + (slot - barWidth) / 2f
                        val barH = (bars[i] * h).coerceAtLeast(2f)
                        drawRect(
                            color = barColor,
                            topLeft = Offset(x, h - barH),
                            size = androidx.compose.ui.geometry.Size(barWidth, barH)
                        )
                        val peakY = h - peaks[i] * h
                        drawLine(
                            color = peakColor,
                            start = Offset(x, peakY),
                            end = Offset(x + barWidth, peakY),
                            strokeWidth = 2f
                        )
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    listOf("20", "60", "250", "1k", "4k", "16k").forEach { label ->
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val clipping = peakDb >= -1f
                Text(
                    "Level puncak: " + String.format(java.util.Locale.US, "%.1f", peakDb) + " dB" +
                        if (clipping) " — CLIPPING, turunkan gain/preamp" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (clipping) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Data FFT asli dari output audio. Bar datar berarti tidak ada audio yang diputar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Baca EQ RySound aktif: Triple(20 nilai dB, preamp, enabled). Kosong bila gagal. */
private fun readLiveEq(): Triple<List<Float>, Float, Boolean> {
    val r = Root.sh("cat /data/adb/sound_universal/settings.json")
    if (!r.ok) return Triple(emptyList(), 0f, false)
    return try {
        val j = JSONObject(r.out)
        val values = (0 until 20).map { j.optDouble("eq$it", 0.0).toFloat() }
        Triple(values, j.optDouble("preamp", 0.0).toFloat(), j.optBoolean("enabled", false))
    } catch (_: Exception) {
        Triple(emptyList(), 0f, false)
    }
}

private fun formatDuration(totalSeconds: Int): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return when {
        h > 0 -> "${h}j ${m}m"
        m > 0 -> "${m}m ${s}d"
        else -> "${s}d"
    }
}

/** Statistik dengar persisten: Triple(totalDetik, totalLagu, laguTerakhir). */
private fun loadAudioStats(context: Context): Triple<Long, Int, List<String>> {
    val p = context.getSharedPreferences("mora_audio_stats", Context.MODE_PRIVATE)
    val recent = try {
        val arr = org.json.JSONArray(p.getString("recent", "[]") ?: "[]")
        (0 until arr.length()).map { arr.optString(it) }
    } catch (_: Exception) {
        emptyList()
    }
    return Triple(p.getLong("seconds", 0L), p.getInt("tracks", 0), recent)
}

private fun saveAudioStats(context: Context, seconds: Long, tracks: Int, recent: List<String>) {
    val arr = org.json.JSONArray()
    recent.forEach { arr.put(it) }
    context.getSharedPreferences("mora_audio_stats", Context.MODE_PRIVATE).edit()
        .putLong("seconds", seconds)
        .putInt("tracks", tracks)
        .putString("recent", arr.toString())
        .apply()
}
