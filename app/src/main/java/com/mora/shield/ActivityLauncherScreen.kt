package com.mora.shield

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// Peluncur Aktivitas — buka aktivitas apa pun dari
// aplikasi terpasang (lewat root `am start`, termasuk
// aktivitas yang tidak diekspor).
// =====================================================

private data class ActApp(val pkg: String, val label: String)
private data class ActEntry(val name: String, val exported: Boolean)

@Composable
fun ActivityLauncherScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<ActApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<ActApp?>(null) }
    var activities by remember { mutableStateOf<List<ActEntry>>(emptyList()) }
    var actQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.getInstalledApplications(0)
                .map { ActApp(it.packageName, pm.getApplicationLabel(it).toString()) }
                .sortedBy { it.label.lowercase() }
        }
        loading = false
    }

    fun openApp(app: ActApp) {
        selected = app; actQuery = ""
        scope.launch {
            activities = withContext(Dispatchers.IO) {
                runCatching {
                    val info = ctx.packageManager.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES)
                    (info.activities ?: emptyArray()).map { ActEntry(it.name, it.exported) }.sortedBy { it.name }
                }.getOrDefault(emptyList())
            }
        }
    }

    fun launch(app: ActApp, act: ActEntry) {
        scope.launch {
            val comp = "${app.pkg}/${act.name}"
            val r = withContext(Dispatchers.IO) { Root.sh("am start -n '$comp'") }
            Store.message = if (r.ok && !r.out.contains("Error")) "Membuka ${act.name.substringAfterLast('.')}" else "Gagal: ${humanizeError(r.out)}"
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageIntro("Peluncur Aktivitas", "Buka layar (activity) apa pun dari aplikasi terpasang, termasuk yang tidak diekspor — lewat root.")
        OutlinedTextField(query, { query = it }, label = { Text("Cari aplikasi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp)); Text("Memindai aplikasi…")
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                items(apps.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }, key = { it.pkg }) { app ->
                    MoraCard(onClick = { openApp(app) }) {
                        Text(app.label, fontWeight = FontWeight.SemiBold)
                        Text(app.pkg, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(actQuery, { actQuery = it }, label = { Text("Cari aktivitas") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (activities.isEmpty()) {
                        Text("Tidak ada aktivitas terbaca.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            items(activities.filter { it.name.contains(actQuery, true) }, key = { it.name }) { act ->
                                TextButton({ launch(app, act) }, modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(act.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        if (act.exported) StatusChip("exported")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ selected = null }) { Text("Tutup") } }
        )
    }
}
