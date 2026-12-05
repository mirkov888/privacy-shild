package com.mora.shield

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Ikon kontrol pemutar (tidak semua ada di material-icons-core).
private val PauseIcon: ImageVector = ImageVector.Builder(
    name = "Pause", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
        moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
    }
}.build()

private val SkipNextIcon: ImageVector = ImageVector.Builder(
    name = "SkipNext", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(6f, 6f); lineTo(15f, 12f); lineTo(6f, 18f); close()
        moveTo(16f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(16f, 18f); close()
    }
}.build()

private val SkipPrevIcon: ImageVector = ImageVector.Builder(
    name = "SkipPrev", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(18f, 6f); lineTo(9f, 12f); lineTo(18f, 18f); close()
        moveTo(6f, 6f); lineTo(8f, 6f); lineTo(8f, 18f); lineTo(6f, 18f); close()
    }
}.build()

private fun fmtDuration(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}

@Composable
fun MusicPlayerScreen() {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var eqTick by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        MusicEngine.init(context)
        if (MusicEngine.songs.isEmpty() && !MusicEngine.scanning) MusicEngine.scan()
    }

    val song = MusicEngine.currentSong
    val shown = MusicEngine.songs.withIndex().filter { (_, s) ->
        query.isBlank() || s.title.contains(query, true) || s.artist.contains(query, true)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MoraCard {
                SectionHeader("Sedang diputar", song?.artist?.takeIf { it.isNotBlank() } ?: "Pemutar musik lokal")
                Text(
                    song?.title ?: "Belum ada lagu dipilih",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                val dur = MusicEngine.durationMs
                Slider(
                    value = if (dur > 0) MusicEngine.positionMs.toFloat() / dur else 0f,
                    onValueChange = { frac -> if (dur > 0) MusicEngine.seekTo((frac * dur).toLong()) },
                    enabled = song != null && dur > 0,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtDuration(MusicEngine.positionMs), style = MaterialTheme.typography.bodySmall)
                    Text(fmtDuration(dur), style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { MusicEngine.previous() }, enabled = MusicEngine.songs.isNotEmpty()) {
                        Icon(SkipPrevIcon, contentDescription = "Sebelumnya", modifier = Modifier.size(36.dp))
                    }
                    IconButton(onClick = { MusicEngine.toggle() }, enabled = MusicEngine.songs.isNotEmpty()) {
                        Icon(
                            if (MusicEngine.isPlaying) PauseIcon else Icons.Filled.PlayArrow,
                            contentDescription = if (MusicEngine.isPlaying) "Jeda" else "Putar",
                            modifier = Modifier.size(48.dp)
                        )
                    }
                    IconButton(onClick = { MusicEngine.next() }, enabled = MusicEngine.songs.isNotEmpty()) {
                        Icon(SkipNextIcon, contentDescription = "Berikutnya", modifier = Modifier.size(36.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(MusicEngine.shuffle, { MusicEngine.shuffle = !MusicEngine.shuffle }, { Text("Acak") })
                    FilterChip(MusicEngine.repeatMode == 1, { MusicEngine.repeatMode = if (MusicEngine.repeatMode == 1) 0 else 1 }, { Text("Ulang semua") })
                    FilterChip(MusicEngine.repeatMode == 2, { MusicEngine.repeatMode = if (MusicEngine.repeatMode == 2) 0 else 2 }, { Text("Ulang satu") })
                }
                if (MusicEngine.statusLine.isNotBlank()) {
                    Text(MusicEngine.statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item {
            MoraCard {
                SectionHeader("Equalizer", "EQ 5-band untuk pemutar ini — untuk EQ sistem pakai Mora Audio")
                val info = remember(eqTick, MusicEngine.isPlaying) { MusicEngine.equalizerInfo() }
                if (info == null) {
                    Text(
                        "Putar satu lagu dulu agar equalizer aktif.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val (bands, range) = info
                    val presets = remember(eqTick) { MusicEngine.presetNames() }
                    if (presets.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            presets.take(4).forEachIndexed { i, name ->
                                FilterChip(false, {
                                    MusicEngine.usePreset(context, i)
                                    eqTick++
                                }, { Text(name) })
                            }
                        }
                    }
                    for (band in 0 until bands) {
                        val level = remember(eqTick, band) { MusicEngine.bandLevel(band) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Band ${band + 1}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.size(width = 56.dp, height = 20.dp))
                            Slider(
                                value = level.toFloat(),
                                onValueChange = { v ->
                                    MusicEngine.setBandLevel(context, band, v.toInt())
                                    eqTick++
                                },
                                valueRange = range[0].toFloat()..range[1].toFloat(),
                                modifier = Modifier.weight(1f)
                            )
                            Text("${level / 100} dB", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                OutlinedButton(onClick = { Store.requestedTab = 19 }) { Text("Buka EQ Mora Audio (sistem)") }
            }
        }

        item {
            MoraCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionHeader("Daftar lagu", "${MusicEngine.songs.size} lagu dari folder Music/Download")
                    }
                    IconButton(onClick = { MusicEngine.scan() }, enabled = !MusicEngine.scanning) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Pindai ulang")
                    }
                }
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Cari lagu / artis") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        itemsIndexed(shown, key = { _, iv -> iv.value.path }) { _, iv ->
            val (index, s) = iv
            val isCurrent = index == MusicEngine.currentIndex
            MoraCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().clickable { MusicEngine.playIndex(index) }
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.title,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            listOf(s.artist, fmtDuration(s.durationMs)).filter { it.isNotBlank() && it != "0:00" }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isCurrent) StatusChip(if (MusicEngine.isPlaying) "Diputar" else "Jeda")
                }
            }
        }
    }
}
