
@file:OptIn(ExperimentalMaterial3Api::class)

package com.mora.shield

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.text.selection.SelectionContainer

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Build as BuildIcon

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Ikon Terminal (">_") untuk bilah bawah — tidak ada di material-icons-core. */
val TerminalIcon: ImageVector = ImageVector.Builder(
    name = "Terminal",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(6.5f, 4.5f)
        lineTo(15f, 12f)
        lineTo(6.5f, 19.5f)
        lineTo(4.8f, 17.8f)
        lineTo(11.6f, 12f)
        lineTo(4.8f, 6.2f)
        close()
    }
    path(fill = SolidColor(Color.Black)) {
        moveTo(13f, 17f)
        lineTo(20.5f, 17f)
        lineTo(20.5f, 19.2f)
        lineTo(13f, 19.2f)
        close()
    }
}.build()

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Refresh rate maksimum panel (mis. 120 Hz) bila diaktifkan di Mode Pengembang
        // (default aktif) agar animasi UI sehalus mungkin.
        val devPrefs = getSharedPreferences("mora_dev", Context.MODE_PRIVATE)
        if (devPrefs.getBoolean("force120", true)) {
            applyMaxRefreshRate(this, true)
        }
        // Meminta izin notifikasi Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                1
            )
        }

        // Membaca konfigurasi service
        val prefs = getSharedPreferences("mora", Context.MODE_PRIVATE)
        Store.appLock = prefs.getBoolean("applock", false)
        if (prefs.getBoolean("secure", true)) {
            window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }

        if (prefs.getBoolean("service", true)) {
            try {
                val serviceIntent = Intent(
                    this,
                    EventService::class.java
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }

            } catch (e: Exception) {
                Store.message =
                    "Pemantau gagal dimulai: ${e.message ?: "Unknown error"}"
            }
        }

        // Menjalankan UI Material 3
        handleShortcutIntent(intent)
        setContent {
            MoraTheme {
                MoraApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    /** Pintasan aplikasi & widget: extra "route" membuka layar, extra "action" menjalankan aksi. */
    private fun handleShortcutIntent(intent: Intent?) {
        if (intent == null) return
        val route = intent.getIntExtra("route", -1)
        if (route >= 0) Store.requestedTab = route
        when (intent.getStringExtra("action")) {
            "clear_ram" -> Thread { Store.message = KernelManager.clearRam() }.start()
            "profile_performance" -> Thread {
                KernelManager.applyProfile("performance")
                Store.message = "Profil Performa diterapkan"
            }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        if (Store.appLock && android.os.SystemClock.elapsedRealtime() - Store.lastPause > 30000L) Store.unlocked = false

        Store.refresh(applicationContext, force = false)
        Store.startPolling(applicationContext)
    }

    override fun onPause() {
        Store.lastPause = android.os.SystemClock.elapsedRealtime()
        Store.stopPolling()
        super.onPause()
    }
}

// =====================================================
// MORA SHIELD APP
// =====================================================

@Composable
fun MoraApp() {
    if (Store.appLock && !Store.unlocked) {
        LockScreen()
        return
    }

    var selectedTab by rememberSaveable {
        mutableIntStateOf(0)
    }

    // Sub-layar (indeks >= 4, selain tab Terminal 34) dibuka dari "Lainnya" (3): Back kembali ke sana, bukan keluar aplikasi.
    BackHandler(enabled = selectedTab >= 4 && selectedTab != 34) { selectedTab = if (selectedTab == 36) 35 else 3 }

    // Navigasi programatik (mis. tombol "Jelaskan AI" dari Terminal).
    LaunchedEffect(Store.requestedTab) {
        Store.requestedTab?.let {
            selectedTab = it
            Store.requestedTab = null
        }
    }

    val snackbarHostState = remember {
        SnackbarHostState()
    }
    // Keep each destination's rememberSaveable state while switching bottom navigation.
    val screenStateHolder = rememberSaveableStateHolder()

    val message = Store.message

    // Menampilkan pesan aplikasi
    LaunchedEffect(message) {
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            Store.message = null
        }
    }

    val navItems = listOf("Beranda" to 0, "Monitor" to 1, "Aplikasi" to 2, "Terminal" to 34, "Lainnya" to 3)

    // D-pad Flipper: navigasi fokus Compose ke SEMUA kontrol di layar aktif
    // (tombol, kartu, saklar, slider, chip, kolom teks). Atas/bawah/kiri/kanan
    // pindah sorotan secara spasial + auto-scroll; OK mengaktifkan kontrol
    // tersorot lewat key event DPAD_CENTER (sama seperti keyboard fisik);
    // kiri/kanan di tepi layar ganti tab utama. Sentuh opsi DIMATIKAN:
    // hanya panel D-pad yang menerima sentuhan (dialog popup tetap diketuk).
    val flipper = ThemePrefs.style == ThemePrefs.STYLE_FLIPPER
    val focusManager = LocalFocusManager.current
    val hostView = LocalView.current
    fun flipperCycleTab(delta: Int) {
        val current = navItems.indexOfFirst { it.second == selectedTab }.let { if (it < 0) navItems.lastIndex else it }
        selectedTab = navItems[(current + delta + navItems.size) % navItems.size].second
    }
    // Ada kontrol yang sedang tersorot di area konten? Dilacak dari
    // onFocusChanged konten, bukan View.hasFocus yang selalu true.
    var flipperHasFocus by remember { mutableStateOf(false) }
    fun flipperMove(direction: FocusDirection) {
        if (!flipperHasFocus) {
            // Belum ada sorotan: bawah/kiri/kanan ke kontrol pertama,
            // atas ke kontrol terakhir. Jangan langsung ganti tab.
            focusManager.moveFocus(
                if (direction == FocusDirection.Up) FocusDirection.Previous else FocusDirection.Next
            )
            return
        }
        if (!focusManager.moveFocus(direction)) {
            // Tepi atas/bawah: putar ke kontrol pertama/terakhir.
            focusManager.moveFocus(
                if (direction == FocusDirection.Up) FocusDirection.Previous else FocusDirection.Next
            )
        }
    }
    fun flipperSide(delta: Int) {
        if (!flipperHasFocus) {
            focusManager.moveFocus(FocusDirection.Next)
            return
        }
        val moved = focusManager.moveFocus(
            if (delta < 0) FocusDirection.Left else FocusDirection.Right
        )
        if (!moved) flipperCycleTab(delta)
    }
    fun flipperOk() {
        if (!flipperHasFocus) {
            // OK pertama hanya menyorot, tidak mengaktifkan apa pun.
            focusManager.moveFocus(FocusDirection.Next)
            return
        }
        val target = hostView.findFocus() ?: hostView
        val now = android.os.SystemClock.uptimeMillis()
        target.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        target.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
    }
    // Layar berganti: lepas sorotan lama agar D-pad mulai bersih dari atas.
    LaunchedEffect(selectedTab, flipper) {
        if (flipper) focusManager.clearFocus(force = true)
    }
    fun flipperBack() {
        selectedTab = when {
            selectedTab == 36 -> 35
            selectedTab >= 4 && selectedTab != 34 -> 3
            selectedTab != 0 -> 0
            else -> 0
        }
    }
    val pageTitle = when (selectedTab) {
        0 -> "Beranda"
        1 -> "Monitor"
        2 -> "Aplikasi"
        4 -> "Pengaturan"
        5 -> "Mora Core"
        6 -> "Alat"
        7 -> "Statistik aplikasi"
        8 -> "Terminal"
        11 -> "Integrasi Modul v3.8"
        12 -> "Kontrol aplikasi"
        13 -> "Lokasi per Aplikasi"
        14 -> "Identitas Perangkat per Aplikasi"
        15 -> "Kontrol Izin & Sensor per Aplikasi"
        16 -> "Mora Identity Studio"
        17 -> "Jaringan & WiFi"
        18 -> "Asisten AI"
        19 -> "Mora Audio"
        20 -> "Manajer Modul"
        21 -> "WebUI Modul"
        22 -> "Pusat Sistem"
        23 -> "Sistem Kedua (DSU)"
        24 -> "Flash & Recovery"
        25 -> "Fastboot via OTG"
        26 -> "Linux (chroot)"
        27 -> "Kernel & Performa"
        28 -> "Game Space"
        29 -> "Log Sistem"
        30 -> "Peluncur Aktivitas"
        31 -> "Mirror Layar"
        32 -> "Dexopt per Aplikasi"
        33 -> "Mode Pengembang"
        34 -> "Terminal"
        35 -> "Browser Privasi"
        36 -> "Ekstensi Browser"
        37 -> "Backup Aplikasi"
        38 -> "Firewall per Aplikasi"
        39 -> "Ad-blocker Hosts"
        40 -> "Pemutar Musik"
        41 -> "Server & Bot"
        42 -> "Pengunduh"
        43 -> "Kernel Mora"
        44 -> "DevShell"
        45 -> "Kali NetHunter"
        9 -> "Keamanan & Privasi"
        10 -> "Statistik Jaringan"
        else -> "Lainnya"
    }
    val icons = listOf(Icons.Filled.Home, Icons.Filled.Notifications, Icons.Filled.List, TerminalIcon, Icons.Filled.BuildIcon)

    Scaffold(

        // ================= TOP BAR =================

        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (ThemePrefs.style == ThemePrefs.STYLE_FLIPPER) {
                        FlipperMascot(Modifier.size(52.dp).padding(start = 8.dp))
                    }
                },

                // Pada sub-layar (>= 4) judul dikosongkan agar PageIntro menjadi satu-satunya judul.
                title = {
                    if (selectedTab < 4 || flipper) {
                        Column {
                            Text(
                                text = "Mora Shield",
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = pageTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },

                actions = {
                    IconButton(
                        enabled = !flipper,
                        onClick = {
                            Store.refresh(Store.appCtx)
                        },
                        modifier = if (flipper) Modifier.focusProperties { canFocus = false } else Modifier
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Muat ulang"
                        )
                    }
                }
            )
        },

        // ================= BOTTOM NAVIGATION =================

        bottomBar = {
            if (flipper) {
                FlipperDpadPanel(
                    label = pageTitle + "  |  sentuh opsi mati, pakai D-pad  OK: pilih",
                    onUp = { flipperMove(FocusDirection.Up) },
                    onDown = { flipperMove(FocusDirection.Down) },
                    onLeft = { flipperSide(-1) },
                    onRight = { flipperSide(1) },
                    onOk = { flipperOk() },
                    onBack = { flipperBack() }
                )
            } else NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp
            ) {

                navItems.forEachIndexed { index, (title, route) ->

                    NavigationBarItem(
                        selected = if (route == 3) selectedTab >= 3 && selectedTab != 34 else selectedTab == route,

                        onClick = {
                            selectedTab = route
                        },

                        icon = {
                            Icon(
                                imageVector = icons[index],
                                contentDescription = title
                            )
                        },

                        label = {
                            Text(
                                text = title,
                                maxLines = 1
                            )
                        }
                    )
                }
            }
        },

        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState
            )
        }

    ) { innerPadding ->

        Box(Modifier.fillMaxSize().padding(innerPadding)) {
        Column(
            modifier = Modifier.fillMaxSize()
                .onFocusChanged { flipperHasFocus = it.hasFocus }
        ) {

            // Indikator proses
            if (Store.busy) {
                LinearProgressIndicator(
                    modifier = Modifier
                )
            }

            // ================= SCREEN CONTENT =================

            // Flipper: tanpa Crossfade. Dua layar hidup bersamaan membuat
            // node fokus ganda dan sorotan D-pad melompat ke layar lama.
            if (flipper) {
                val tab = selectedTab
                screenStateHolder.SaveableStateProvider(key = tab) {
                    FlipperScreenContent(tab) { route -> selectedTab = route }
                }
            } else Crossfade(
                targetState = selectedTab,
                animationSpec = tween(durationMillis = 220),
                label = "mora-screen-transition"
            ) { tab ->
                screenStateHolder.SaveableStateProvider(key = tab) {
                    FlipperScreenContent(tab) { route -> selectedTab = route }
                }
            }
        }
        if (flipper) {
            // Kunci sentuh opsi: semua sentuhan di area konten ditelan di
            // pass Initial sebelum sampai ke kontrol. Panel D-pad ada di
            // bottomBar (di luar Box ini) jadi tetap bisa ditekan.
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                                .changes.forEach { it.consume() }
                        }
                    }
                }
            )
        }
        }
    }

    // ================= TEXT DIALOG =================

    if (Store.textDialogOpen) {

        AlertDialog(

            onDismissRequest = {
                Store.textDialogOpen = false
            },

            title = {
                Text(Store.textDialogTitle)
            },

            text = {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {

                    SelectionContainer {
                        Text(
                            text = Store.textDialogBody,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },

            confirmButton = {
                TextButton(
                    onClick = {
                        Store.textDialogOpen = false
                    }
                ) {
                    Text("Tutup")
                }
            }
        )
    }
}


@Composable
fun FlipperScreenContent(tab: Int, onSelect: (Int) -> Unit) {
        when (tab) {
            0 -> HomeScreen()
            1 -> ActivityMonitorScreen()
            2 -> AppsScreen()
            3 -> MoreScreen(onSelect = onSelect)
            4 -> SettingsScreen()
            5 -> MoraCoreScreen()
            6 -> ToolsScreen()
            7 -> AppUsageScreen()
            8 -> TerminalScreen()
            11 -> ModuleV36Screen()
            12 -> AppControlScreen()
            13 -> PerAppLocationScreen()
            14 -> PerAppIdentityScreen()
            15 -> PerAppPrivacyScreen()
            16 -> IdentityStudioScreen()
            17 -> NetworkToolsScreen()
            18 -> AiAssistantScreen()
            19 -> MoraAudioScreen()
            20 -> ModuleManagerScreen()
            21 -> ModuleWebUiScreen()
            22 -> SystemCenterScreen()
            23 -> DsuScreen()
            24 -> FlashScreen()
            25 -> FastbootHostScreen()
            26 -> LinuxScreen()
            27 -> KernelScreen()
            28 -> GameSpaceScreen()
            29 -> LogViewerScreen()
            30 -> ActivityLauncherScreen()
            31 -> MirrorScreen()
            32 -> DexoptScreen()
            33 -> DevModeScreen()
            34 -> TerminalHubScreen()
            35 -> PrivacyBrowserScreen()
            36 -> ExtensionsScreen()
            37 -> BackupScreen()
            38 -> FirewallScreen()
            39 -> HostsScreen()
            40 -> MusicPlayerScreen()
            41 -> ServerBotScreen()
            42 -> DownloadScreen()
            43 -> MoraKernelScreen()
            44 -> DevShellScreen()
            45 -> KaliScreen()
            9 -> ActivityMonitorScreen(initialSection = "SECURITY")
            10 -> ActivityMonitorScreen(initialSection = "NETWORK")
        }
}

@Composable
fun LockScreen() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            Store.lastPause = android.os.SystemClock.elapsedRealtime()
            Store.unlocked = true
        }
    }
    val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
    fun ask() {
        @Suppress("DEPRECATION")
        val i = km.createConfirmDeviceCredentialIntent("Mora Shield", "Verifikasi untuk membuka")
        if (i == null) Store.unlocked = true else launcher.launch(i)
    }
    LaunchedEffect(Store.unlocked) { if (!Store.unlocked) ask() }
    androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            Text("Mora Shield terkunci", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp))
            androidx.compose.material3.Button(onClick = { ask() }) { Text("Buka kunci") }
        }
    }
}
