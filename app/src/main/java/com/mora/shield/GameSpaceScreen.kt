package com.mora.shield

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// Game Space — daftar game + mode Performa sekali ketuk.
// Game terdeteksi otomatis (kategori GAME) dan bisa
// ditambah manual; pilihan disimpan di SharedPreferences.
// =====================================================

private const val GAME_PREFS = "mora_games"

private data class GameApp(val pkg: String, val label: String, val icon: Drawable?, val lastPlayed: Long)

private fun loadGames(ctx: Context): List<GameApp> {
    val pm = ctx.packageManager
    val prefs = ctx.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE)
    val manual = prefs.getStringSet("manual", emptySet()) ?: emptySet()
    val removed = prefs.getStringSet("removed", emptySet()) ?: emptySet()
    val last = prefs.getString("last", "") ?: ""
    val lastMap = last.split(";").mapNotNull {
        val p = it.split("="); if (p.size == 2) p[0] to (p[1].toLongOrNull() ?: 0L) else null
    }.toMap()
    val apps = pm.getInstalledApplications(0)
    return apps.filter { app ->
        val isGame = app.category == ApplicationInfo.CATEGORY_GAME
        (isGame || app.packageName in manual) && app.packageName !in removed &&
            pm.getLaunchIntentForPackage(app.packageName) != null
    }.map { app ->
        GameApp(app.packageName, pm.getApplicationLabel(app).toString(), runCatching { pm.getApplicationIcon(app) }.getOrNull(), lastMap[app.packageName] ?: 0L)
    }.sortedWith(compareByDescending<GameApp> { it.lastPlayed }.thenBy { it.label.lowercase() })
}

private fun loadUserApps(ctx: Context): List<GameApp> {
    val pm = ctx.packageManager
    return pm.getInstalledApplications(0)
        .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && pm.getLaunchIntentForPackage(it.packageName) != null }
        .map { GameApp(it.packageName, pm.getApplicationLabel(it).toString(), runCatching { pm.getApplicationIcon(it) }.getOrNull(), 0L) }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun GameSpaceScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var games by remember { mutableStateOf<List<GameApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf("balanced") }
    var showAdd by remember { mutableStateOf(false) }
    var userApps by remember { mutableStateOf<List<GameApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            loading = true
            games = withContext(Dispatchers.IO) { loadGames(ctx) }
            profile = withContext(Dispatchers.IO) { KernelManager.activeProfile() }
            loading = false
        }
    }

    fun launch(game: GameApp, performance: Boolean) {
        scope.launch {
            busy = true
            if (performance) {
                withContext(Dispatchers.IO) { KernelManager.applyProfile("performance") }
                profile = "performance"
            }
            val prefs = ctx.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE)
            val last = prefs.getString("last", "") ?: ""
            val map = last.split(";").mapNotNull {
                val p = it.split("="); if (p.size == 2) p[0] to (p[1].toLongOrNull() ?: 0L) else null
            }.toMap().toMutableMap()
            map[game.pkg] = System.currentTimeMillis()
            prefs.edit().putString("last", map.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()
            busy = false
            val intent = ctx.packageManager.getLaunchIntentForPackage(game.pkg)
            if (intent != null) ctx.startActivity(intent) else Store.message = "Tidak bisa membuka ${game.label}"
            reload()
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageIntro("Game Space", "Mainkan game dengan profil Performa (governor + frekuensi CPU/GPU maks). Pulihkan ke Seimbang setelah selesai bermain.")
        MoraCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Profil aktif", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                StatusChip(when (profile) { "performance" -> "Performa"; "battery" -> "Hemat"; else -> "Seimbang" })
                IconButton(onClick = { reload() }) { Icon(Icons.Filled.Refresh, "Muat ulang") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    scope.launch {
                        busy = true
                        withContext(Dispatchers.IO) { KernelManager.applyProfile("balanced") }
                        profile = "balanced"; busy = false
                        Store.message = "Profil Seimbang dipulihkan"
                    }
                }, enabled = !busy) { Text("Pulihkan Seimbang") }
                OutlinedButton({
                    scope.launch {
                        userApps = withContext(Dispatchers.IO) { loadUserApps(ctx) }
                        showAdd = true
                    }
                }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("Tambah game") }
            }
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp)); Text("Memindai game…")
            }
        } else if (games.isEmpty()) {
            MoraCard { EmptyHint("Belum ada game terdeteksi. Ketuk \"Tambah game\" untuk memilih aplikasi secara manual.") }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                items(games, key = { it.pkg }) { game ->
                    MoraCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            game.icon?.let { Image(it.toBitmap(96, 96).asImageBitmap(), null, Modifier.size(44.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(game.label, fontWeight = FontWeight.SemiBold)
                                Text(game.pkg, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ launch(game, true) }, enabled = !busy) {
                                Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Main (Performa)")
                            }
                            OutlinedButton({ launch(game, false) }, enabled = !busy) { Text("Main biasa") }
                            TextButton({
                                val prefs = ctx.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE)
                                val removed = (prefs.getStringSet("removed", emptySet()) ?: emptySet()) + game.pkg
                                val manual = (prefs.getStringSet("manual", emptySet()) ?: emptySet()) - game.pkg
                                prefs.edit().putStringSet("removed", removed).putStringSet("manual", manual).apply()
                                reload()
                            }) { Text("Hapus") }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Tambah game") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, label = { Text("Cari aplikasi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(userApps.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }, key = { it.pkg }) { app ->
                            TextButton({
                                val prefs = ctx.getSharedPreferences(GAME_PREFS, Context.MODE_PRIVATE)
                                val manual = (prefs.getStringSet("manual", emptySet()) ?: emptySet()) + app.pkg
                                val removed = (prefs.getStringSet("removed", emptySet()) ?: emptySet()) - app.pkg
                                prefs.edit().putStringSet("manual", manual).putStringSet("removed", removed).apply()
                                showAdd = false; query = ""
                                reload()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("${app.label} — ${app.pkg}", modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ showAdd = false }) { Text("Tutup") } }
        )
    }
}
