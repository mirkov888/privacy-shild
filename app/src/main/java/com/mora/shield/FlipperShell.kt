package com.mora.shield

import android.app.Activity
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val ShellBlack = Color(0xFF161006)
private val ShellBody = Color(0xFFFF8A00)
private val ShellLcd = Color(0xFFFFB84D)
private val ShellLcdSoft = Color(0xFFFFC978)
private val ShellLcdPale = Color(0xFFFFD9A0)

/**
 * Shell Flipper v3.14.6: LCD SATU area penuh, tanpa duplikasi.
 *
 * Tes HP v3.14.5: panel atas (layar fitur asli) tidak bisa digeser,
 * panel bawah (MENU D-PAD) bisa, isinya dobel dan makan tempat.
 * Sekarang:
 * - Tab utama, Lainnya, dan Pengaturan: daftar menu/opsi D-pad
 *   memenuhi LCD. Layar asli Pengaturan tidak ditampilkan lagi.
 * - Layar fitur: dirender setinggi LCD PERSIS (bukan ditanam 3x lalu
 *   digeser offset seperti v3.14.6, itu penyebab konten kepotong,
 *   overlay PAGE menutupi, dan area oranye kosong). D-pad mengirim
 *   KeyEvent Android asli ke layar: atas/bawah/kiri/kanan memindah
 *   fokus Compose (daftar ikut scroll sendiri), OK = DPAD_CENTER
 *   mengaktifkan tombol/toggle/kolom teks terfokus, kiri/kanan pada
 *   slider mengubah nilai. PAGE membuka daftar aksi Flipper layar
 *   itu, PAGE/BACK kembali ke layar. Sentuh LCD AKTIF default
 *   (dual input): tap/scroll/slider jari jalan bersama D-pad, tap
 *   elemen memindah fokus/cursor ke elemen itu. Saklar "Sentuh LCD"
 *   di Pengaturan Flipper bisa mematikan sentuh (perilaku v3.15).
 * - MENU lompat ke Lainnya, REFRESH muat ulang status + isi layar,
 *   PAGE lompat 8 item di daftar atau ganti baca/aksi di fitur.
 *
 * Pemisahan bersih: shell hanya dirender saat Flipper aktif; tema
 * Standar/Liquid Glass memakai Scaffold lama persis semula.
 * Sentuh LCD aktif default, panel tombol di luar LCD tetap sentuh.
 *
 * Batasan jujur: dialog popup adalah window terpisah yang modal,
 * panel D-pad tidak terjangkau selama dialog terbuka, jadi dialog
 * dipilih dengan sentuh atau tombol Back HP. Indikator fokus adalah
 * bawaan Material tiap kontrol. Selain itu semua layar fitur, daftar
 * aplikasi, pencarian, form, toggle, dan slider terjangkau D-pad.
 */
private data class FlipperItem(
    val label: String,
    val sub: String = "",
    val value: String = "",
    val header: String? = null,
    val confirm: String? = null,
    val adjust: ((Int) -> Unit)? = null,
    val action: () -> Unit
)

@Composable
fun FlipperShell(route: Int, title: String, onRoute: (Int) -> Unit) {
    val ctx = LocalContext.current
    var cursor by remember(route) { mutableIntStateOf(0) }
    var reading by remember(route) { mutableStateOf(FlipperNav.isFeatureRoute(route)) }
    var scrollStep by remember(route) { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var focusTick by remember(route) { mutableIntStateOf(0) }
    var confirmItem by remember(route) { mutableStateOf<FlipperItem?>(null) }

    fun setStyle(style: Int) {
        ThemePrefs.style = style
        ThemePrefs.save(ctx)
    }
    fun refresh() {
        Store.refresh(ctx)
        refreshTick++
    }

    val items = remember(
        route, Store.installed, Store.cfg, ThemePrefs.style, ThemePrefs.mode,
        ThemePrefs.accent, ThemePrefs.dynamicColor, ThemePrefs.flipperFeedback,
        ThemePrefs.flipperTouch
    ) {
        flipperItems(route, onRoute, ::setStyle, ::refresh, { mode ->
            ThemePrefs.mode = mode
            ThemePrefs.save(ctx)
        }, { ThemePrefs.save(ctx) }) {
            reading = true
            focusTick++
        }
    }
    val confirmItems = confirmItem?.let { pending ->
        listOf(
            FlipperItem("Ya, aktifkan", pending.confirm ?: "") {
                pending.action()
                confirmItem = null
                cursor = 0
            },
            FlipperItem("Batal", "Tidak jadi diubah") {
                confirmItem = null
                cursor = 0
            }
        )
    }
    val activeItems = confirmItems ?: items
    val safeCursor = FlipperNav.clampCursor(cursor, activeItems.size)
    val showReader = reading && confirmItem == null && FlipperNav.isFeatureRoute(route)

    /** Aktivasi item daftar: dipakai OK D-pad dan tap sentuh, jalur sama persis. */
    fun activateItem(item: FlipperItem) {
        if (confirmItem == null && item.confirm != null) {
            confirmItem = item
            cursor = 0
        } else {
            item.action()
        }
    }

    fun press(key: FlipperKey) {
        if (confirmItem != null) {
            when (key) {
                FlipperKey.Back -> {
                    confirmItem = null
                    cursor = 0
                    return
                }
                FlipperKey.Menu, FlipperKey.Refresh, FlipperKey.Page -> return
                else -> Unit
            }
        }
        // Layar fitur: D-pad adalah KeyEvent asli, bukan cursor menu.
        // BACK tidak didispatch: akan memicu BackHandler dan rekursi.
        // BACK panel membuka daftar aksi lewat state machine di bawah.
        if (showReader && key != FlipperKey.Page && key != FlipperKey.Menu &&
            key != FlipperKey.Refresh && key != FlipperKey.Back
        ) {
            val code = when (key) {
                FlipperKey.Up -> KeyEvent.KEYCODE_DPAD_UP
                FlipperKey.Down -> KeyEvent.KEYCODE_DPAD_DOWN
                FlipperKey.Left -> KeyEvent.KEYCODE_DPAD_LEFT
                FlipperKey.Right -> KeyEvent.KEYCODE_DPAD_RIGHT
                FlipperKey.Ok -> KeyEvent.KEYCODE_DPAD_CENTER
                else -> 0
            }
            val activity = ctx as? Activity
            if (activity != null && code != 0) {
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            return
        }
        val current = activeItems.getOrNull(safeCursor)
        val adjust = if (showReader) null else current?.adjust
        val adjustHandled = adjust != null && (key == FlipperKey.Left || key == FlipperKey.Right)
        if (adjustHandled) adjust(if (key == FlipperKey.Left) -1 else 1)
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route, safeCursor, reading = showReader, scrollStep = scrollStep),
            key, activeItems.size, adjustHandled
        )
        when (effect) {
            is FlipperEffect.Activate -> {
                val item = activeItems.getOrNull(effect.cursor) ?: return
                activateItem(item)
            }
            is FlipperEffect.RouteChanged -> {
                if (state.route == route) {
                    cursor = 0
                    reading = FlipperNav.isFeatureRoute(route)
                    scrollStep = 0
                } else {
                    onRoute(state.route)
                }
            }
            FlipperEffect.Refresh -> refresh()
            FlipperEffect.None -> {
                cursor = state.cursor
                reading = state.reading
                scrollStep = state.scrollStep
            }
        }
    }

    BackHandler { press(FlipperKey.Back) }

    val message = Store.message
    LaunchedEffect(message) {
        if (message != null) {
            delay(4000)
            if (Store.message == message) Store.message = null
        }
    }

    Column(Modifier.fillMaxSize().background(ShellBody)) {
        // ===== LCD: satu area penuh berbingkai hitam =====
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ShellLcd)
                .border(3.dp, ShellBlack, RoundedCornerShape(16.dp))
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FlipperMascot(Modifier.size(42.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Mora Shield",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = ShellBlack,
                            maxLines = 1
                        )
                        Text(
                            title,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = ShellBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        when {
                            Store.rootOk == true && Store.installed -> "ROOT+MODUL"
                            Store.rootOk == true -> "ROOT"
                            else -> "CEK..."
                        },
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = ShellBlack
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Beranda" to 0, "Monitor" to 1, "Aplikasi" to 2, "Terminal" to 34, "Lainnya" to 3)
                        .forEach { (label, tabRoute) ->
                            val active = route == tabRoute || (tabRoute == 3 && route >= 4 && route != 34)
                            Box(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = ThemePrefs.flipperTouch) { onRoute(tabRoute) }
                                    .background(if (active) ShellBlack else ShellLcdSoft)
                                    .border(1.dp, ShellBlack, RoundedCornerShape(6.dp))
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = if (active) ShellLcd else ShellBlack,
                                    maxLines = 1
                                )
                            }
                        }
                }
                Spacer(Modifier.height(6.dp))
                if (Store.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != null) {
                    Text(
                        message,
                        Modifier.fillMaxWidth().background(ShellBlack)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = ShellLcd,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    Modifier.fillMaxWidth().background(ShellBlack)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when {
                            confirmItem != null -> "KONFIRMASI"
                            showReader -> "LAYAR: $title"
                            route == 4 -> "PENGATURAN D-PAD"
                            route == 3 -> "SEMUA MENU"
                            else -> "MENU D-PAD"
                        },
                        Modifier.weight(1f),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = ShellLcd,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (showReader) {
                            if (ThemePrefs.flipperTouch) "sentuh + D-pad, PAGE aksi"
                            else "D-pad fokus, PAGE aksi"
                        }
                        else "${safeCursor + 1}/${activeItems.size}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = ShellLcd
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (showReader) {
                        FlipperFeatureScreen(route, refreshTick, focusTick) { onRoute(it) }
                    } else {
                        FlipperMenuList(
                            activeItems, safeCursor, Modifier.fillMaxSize(),
                            touchEnabled = ThemePrefs.flipperTouch
                        ) { index ->
                            // Tap memindah cursor ke item itu lalu aktivasi
                            // jalur OK yang sama: lanjut D-pad dari situ.
                            cursor = index
                            activeItems.getOrNull(index)?.let { activateItem(it) }
                        }
                    }
                }
            }
            // Sentuh LCD aktif default: tanpa overlay, layar fitur dan
            // daftar menerima tap/scroll/slider jari native bersama
            // D-pad. Overlay pemblokir hanya bila saklar Sentuh LCD
            // dimatikan user (perilaku v3.15 D-pad saja).
            if (FlipperNav.lcdTouchBlocked(ThemePrefs.flipperTouch)) {
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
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

        FlipperDpadPanel(
            statusLabel = if (showReader) title else (activeItems.getOrNull(safeCursor)?.label ?: title),
            hint = when {
                showReader && ThemePrefs.flipperTouch -> "sentuh/D-pad, OK aktifkan"
                showReader -> "fokus, OK aktifkan"
                ThemePrefs.flipperTouch -> "ketuk atau OK pilih"
                else -> "OK pilih"
            },
            onUp = { press(FlipperKey.Up) },
            onDown = { press(FlipperKey.Down) },
            onLeft = { press(FlipperKey.Left) },
            onRight = { press(FlipperKey.Right) },
            onOk = { press(FlipperKey.Ok) },
            onBack = { press(FlipperKey.Back) },
            onMenu = { press(FlipperKey.Menu) },
            onRefresh = { press(FlipperKey.Refresh) },
            onPage = { press(FlipperKey.Page) }
        )
    }
}

/**
 * Layar fitur setinggi LCD persis. Konten mengelola scroll-nya sendiri
 * (LazyColumn/verticalScroll di tiap layar), fokus awal diminta lalu
 * dipindah ke elemen fokus pertama supaya D-pad langsung bekerja tanpa
 * sentuh. Tidak ada overlay, tidak ada offset, tidak ada area kosong:
 * latar pucat memenuhi LCD dan daftar mengisi sisa tinggi layar.
 */
@Composable
private fun FlipperFeatureScreen(route: Int, refreshTick: Int, focusTick: Int, onRoute: (Int) -> Unit) {
    val focusRequester = remember(route) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(route, refreshTick, focusTick) {
        runCatching { focusRequester.requestFocus() }
        // Beri layar satu frame untuk compose, lalu fokus elemen pertama.
        delay(60)
        runCatching { focusManager.moveFocus(FocusDirection.Down) }
    }
    Box(
        Modifier.fillMaxSize()
            .clip(RoundedCornerShape(bottomStart = 13.dp, bottomEnd = 13.dp))
            .background(ShellLcdPale)
            .focusRequester(focusRequester)
    ) {
        key(route, refreshTick) {
            ScreenContent(route) { onRoute(it) }
        }
    }
}

private sealed interface FlipperRow {
    data class Header(val title: String) : FlipperRow
    data class Entry(val itemIndex: Int, val item: FlipperItem) : FlipperRow
}

@Composable
private fun FlipperMenuList(
    items: List<FlipperItem>,
    cursor: Int,
    modifier: Modifier = Modifier,
    touchEnabled: Boolean = true,
    onItemTap: (Int) -> Unit = {}
) {
    val rows = remember(items) {
        buildList {
            var lastHeader: String? = null
            items.forEachIndexed { index, item ->
                if (item.header != null && item.header != lastHeader) {
                    add(FlipperRow.Header(item.header))
                    lastHeader = item.header
                }
                add(FlipperRow.Entry(index, item))
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(cursor, rows) {
        val rowIndex = rows.indexOfFirst { it is FlipperRow.Entry && it.itemIndex == cursor }
        if (rowIndex >= 0) listState.animateScrollToItem(rowIndex)
    }
    LazyColumn(state = listState, modifier = modifier.fillMaxWidth()) {
        itemsIndexed(rows) { _, row ->
            when (row) {
                is FlipperRow.Header -> Text(
                    row.title.uppercase(),
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = ShellBlack
                )
                is FlipperRow.Entry -> {
                    val selected = row.itemIndex == cursor
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = touchEnabled) { onItemTap(row.itemIndex) }
                            .background(if (selected) ShellBlack else Color.Transparent)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (selected) "> " else "  ",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = if (selected) ShellLcd else ShellBlack
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.item.label,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = if (selected) ShellLcd else ShellBlack,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (row.item.sub.isNotEmpty()) {
                                Text(
                                    row.item.sub,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = if (selected) ShellLcdSoft else ShellBlack,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (row.item.value.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                row.item.value,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (selected) ShellLcd else ShellBlack,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Daftar item cursor per route. Semua aksi nyata, tidak ada item pajangan. */
private fun flipperItems(
    route: Int,
    onRoute: (Int) -> Unit,
    setStyle: (Int) -> Unit,
    refresh: () -> Unit,
    setMode: (Int) -> Unit,
    saveTheme: () -> Unit,
    onRead: () -> Unit = {}
): List<FlipperItem> {
    fun go(label: String, target: Int, sub: String = "", header: String? = null) =
        FlipperItem(label, sub, header = header) { onRoute(target) }
    fun exitTheme(label: String, style: Int) = FlipperItem(
        label,
        "Keluar dari mode Flipper, UI lama kembali persis",
        value = if (ThemePrefs.style == style) "aktif" else "",
        header = "Tema"
    ) { setStyle(style) }
    fun tail(): List<FlipperItem> = buildList {
        if (route != 3) add(go("Lainnya", 3, "Semua menu fitur", header = "Navigasi"))
        if (route != 4) add(go("Pengaturan", 4, "Tema, mode, saklar modul"))
        if (route != 0) add(go("Beranda", 0))
        add(FlipperItem("Muat ulang status", "Root, modul, konfigurasi") { refresh() })
        add(exitTheme("Tema Standar", ThemePrefs.STYLE_STANDARD))
        add(exitTheme("Tema Liquid Glass", ThemePrefs.STYLE_GLASS))
    }

    return when (route) {
        0 -> listOf(
            go("Monitor", 1, "Aktivitas, keamanan, jaringan", header = "Menu"),
            go("Aplikasi", 2, "Kontrol per aplikasi"),
            go("Terminal", 34, "Shell, DevShell, Kali"),
            go("Lainnya", 3, "Semua menu fitur"),
            go("Pengaturan", 4, "Tema, mode, saklar modul"),
            go("Kernel Mora", 43, "Status kernel dan modul"),
            go("Kali NetHunter", 45, "Chroot Kali dan tools")
        ) + tail().filter { it.label !in setOf("Lainnya", "Pengaturan") }
        1 -> listOf(
            go("Keamanan & Privasi", 9, header = "Menu"),
            go("Statistik Jaringan", 10),
            go("Statistik aplikasi", 7),
            go("Log Sistem", 29)
        ) + tail()
        2 -> listOf(
            go("Kontrol aplikasi", 12, header = "Menu"),
            go("Lokasi per Aplikasi", 13),
            go("Identitas Perangkat", 14),
            go("Kontrol Izin & Sensor", 15),
            go("Firewall per Aplikasi", 38),
            go("Backup Aplikasi", 37),
            go("Dexopt per Aplikasi", 32),
            go("Peluncur Aktivitas", 30)
        ) + tail()
        34 -> listOf(
            go("Terminal", 8, "Shell Android dan root", header = "Menu"),
            go("DevShell", 44, "Preset diagnostik kernel"),
            go("Kali NetHunter", 45, "Chroot Kali dan tools"),
            go("Linux (chroot)", 26),
            go("Server & Bot", 41)
        ) + tail()
        3 -> MoreGroups.flatMap { (group, entries) ->
            entries.map { entry ->
                FlipperItem(entry.title, entry.subtitle, header = group) { onRoute(entry.route) }
            }
        } + listOf(
            FlipperItem("Muat ulang status", "Root, modul, konfigurasi", header = "Tema") { refresh() },
            exitTheme("Tema Standar", ThemePrefs.STYLE_STANDARD),
            exitTheme("Tema Liquid Glass", ThemePrefs.STYLE_GLASS)
        )
        4 -> flipperSettingsItems(onRoute, setStyle, refresh, setMode, saveTheme)
        else -> {
            val shortcuts: List<Pair<String, Int>> = when (route) {
                45 -> listOf("Terminal" to 34, "DevShell" to 44, "Linux (chroot)" to 26)
                43 -> listOf("Kernel & Performa" to 27, "DevShell" to 44)
                44 -> listOf("Terminal" to 34, "Kali NetHunter" to 45, "Kernel Mora" to 43)
                8 -> listOf("Terminal hub" to 34, "DevShell" to 44, "Kali NetHunter" to 45)
                26 -> listOf("Server & Bot" to 41, "Terminal" to 34)
                35 -> listOf("Ekstensi Browser" to 36)
                36 -> listOf("Browser Privasi" to 35)
                20 -> listOf("WebUI Modul" to 21)
                21 -> listOf("Manajer Modul" to 20)
                19 -> listOf("Pemutar Musik" to 40)
                40 -> listOf("Mora Audio" to 19)
                17 -> listOf("Statistik Jaringan" to 10, "Ad-blocker Hosts" to 39, "Firewall" to 38)
                10 -> listOf("Jaringan & WiFi" to 17)
                9 -> listOf("Kontrol Izin & Sensor" to 15, "Firewall" to 38, "Ad-blocker Hosts" to 39)
                else -> emptyList()
            }
            listOf(
                FlipperItem(
                    "Kembali ke layar",
                    "Sentuh atau D-pad fokus elemen, OK aktifkan, kiri/kanan slider",
                    header = "Layar ini"
                ) { onRead() },
                FlipperItem(
                    "Cari / ketik di layar ini",
                    "Kembali ke layar, ketuk kolom teks atau fokus D-pad lalu OK",
                ) { onRead() }
            ) + shortcuts.mapIndexed { index, (label, target) ->
                go(label, target, header = if (index == 0) "Aksi terkait" else null)
            } + tail()
        }
    }
}

/**
 * Pengaturan versi D-pad. Item 0/1 adalah jalur keluar tema (teruji unit
 * test), lalu mode, aksen (kiri/kanan), warna dinamis, dan saklar modul
 * penting yang sama dengan SwitchRow di layar Pengaturan lama.
 */
private fun flipperSettingsItems(
    onRoute: (Int) -> Unit,
    setStyle: (Int) -> Unit,
    refresh: () -> Unit,
    setMode: (Int) -> Unit,
    saveTheme: () -> Unit,
    onRead: () -> Unit = {}
): List<FlipperItem> {
    fun theme(label: String, style: Int) = FlipperItem(
        label,
        if (style == ThemePrefs.STYLE_FLIPPER) "Mode D-pad ini" else "Keluar dari mode Flipper, UI lama kembali persis",
        value = if (ThemePrefs.style == style) "aktif" else "",
        header = "Gaya tampilan"
    ) { setStyle(style) }
    fun mode(label: String, value: Int) = FlipperItem(
        "Mode $label",
        "Dipakai tema Standar/Liquid Glass",
        value = if (ThemePrefs.mode == value) "aktif" else "",
        header = "Mode tampilan"
    ) { setMode(value) }
    fun switch(label: String, key: String, confirm: String? = null): FlipperItem {
        val on = Store.cfg.on(key)
        return FlipperItem(
            label,
            if (Store.installed) "OK ubah, kiri mati, kanan hidup" else "Modul belum terpasang",
            value = if (on) "ON" else "OFF",
            header = "Saklar modul",
            confirm = if (!on) confirm else null,
            // Saklar berkonfirmasi tidak boleh dihidupkan lewat kiri/kanan:
            // hanya OK yang membuka konfirmasi D-pad.
            adjust = if (confirm != null && !on) null else { delta ->
                if (Store.installed) Store.set(key, if (delta > 0) "1" else "0")
            }
        ) {
            if (Store.installed) Store.set(key, if (on) "0" else "1")
            else Store.message = "Modul belum terpasang"
        }
    }
    return listOf(
        theme("Tema Standar", ThemePrefs.STYLE_STANDARD),
        theme("Tema Liquid Glass", ThemePrefs.STYLE_GLASS),
        theme("Tema Flipper", ThemePrefs.STYLE_FLIPPER),
        mode("Sistem", ThemePrefs.MODE_SYSTEM),
        mode("Terang", ThemePrefs.MODE_LIGHT),
        mode("Gelap", ThemePrefs.MODE_DARK),
        FlipperItem(
            "Warna aksen",
            "Kiri/kanan ganti aksen tema lama",
            value = ACCENTS[ThemePrefs.accent.coerceIn(0, ACCENTS.lastIndex)].name,
            header = "Mode tampilan",
            adjust = { delta ->
                ThemePrefs.accent = (ThemePrefs.accent + delta + ACCENTS.size) % ACCENTS.size
                saveTheme()
            }
        ) {
            ThemePrefs.accent = (ThemePrefs.accent + 1) % ACCENTS.size
            saveTheme()
        },
        FlipperItem(
            "Warna dinamis",
            "Material You dari wallpaper",
            value = if (ThemePrefs.dynamicColor) "ON" else "OFF",
            header = "Mode tampilan",
            adjust = { delta ->
                ThemePrefs.dynamicColor = delta > 0
                saveTheme()
            }
        ) {
            ThemePrefs.dynamicColor = !ThemePrefs.dynamicColor
            saveTheme()
        },
        FlipperItem(
            "Getar + suara tombol",
            "Haptic dan clicky panel D-pad",
            value = if (ThemePrefs.flipperFeedback) "ON" else "OFF",
            header = "Mode tampilan",
            adjust = { delta ->
                ThemePrefs.flipperFeedback = delta > 0
                saveTheme()
            }
        ) {
            ThemePrefs.flipperFeedback = !ThemePrefs.flipperFeedback
            saveTheme()
        },
        FlipperItem(
            "Sentuh LCD",
            "Ketuk, geser daftar, slider jari di LCD. Mati = D-pad saja",
            value = if (ThemePrefs.flipperTouch) "ON" else "OFF",
            header = "Mode tampilan",
            adjust = { delta ->
                ThemePrefs.flipperTouch = delta > 0
                saveTheme()
            }
        ) {
            ThemePrefs.flipperTouch = !ThemePrefs.flipperTouch
            saveTheme()
        },
        switch("Pantau mikrofon/kamera/lokasi", "am_on"),
        switch("Blokir iklan dan pelacak", "ads"),
        switch("Blokir telemetri", "telemetry"),
        switch("Acak MAC Wi-Fi", "mac_rand"),
        switch("Matikan IPv6", "ipv6_off"),
        switch("Blokir mikrofon", "mic_block"),
        switch("Blokir kamera", "cam_block"),
        switch("Matikan lokasi", "loc_off"),
        switch("Privasi layar kunci", "lock_priv"),
        switch("Matikan ADB", "adb_off"),
        switch("Matikan NFC", "nfc_off"),
        switch("Matikan Bluetooth", "bt_off"),
        switch("Kunci data USB saat terkunci", "usb_lock"),
        switch("Peringatan Wi-Fi terbuka", "wifi_open"),
        switch("Mode Wi-Fi ketat", "wifi_strict"),
        switch("Firewall saat layar mati", "fw_screenoff"),
        switch(
            "Kill switch modul", "killswitch",
            confirm = "Bila VPN belum aktif, internet akan terputus. Bila terkunci, pakai Perbaiki internet di Beranda."
        ),
        FlipperItem("Muat ulang status", "Root, modul, konfigurasi", header = "Navigasi") { refresh() },
        FlipperItem("Lainnya", "Semua menu fitur") { onRoute(3) },
        FlipperItem("Beranda", "") { onRoute(0) }
    )
}
