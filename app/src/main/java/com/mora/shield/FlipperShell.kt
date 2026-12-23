package com.mora.shield

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val ShellBlack = Color(0xFF111111)
private val ShellLcd = Color(0xFFFFB84D)
private val ShellLcdSoft = Color(0xFFFFC978)

/**
 * Shell UI Flipper (v3.14.5): rombak total, bukan tambalan fokus Compose.
 *
 * Pemisahan bersih: composable ini HANYA dirender saat gaya Flipper aktif.
 * Tema Standar/Liquid Glass memakai Scaffold lama di MainActivity tanpa
 * panel D-pad, overlay, kursor, atau perubahan layout apa pun.
 *
 * Navigasi dimiliki shell lewat [FlipperNav] (cursor index eksplisit):
 * atas/bawah pindah cursor (wrap), kiri/kanan ganti tab atau ubah nilai
 * item tersorot, OK aktifkan item cursor, BACK kembali (tidak pernah buntu).
 * Bar cursor hitam teks oranye selalu terlihat, daftar auto-scroll.
 *
 * Sentuh opsi mati: baris menu tidak punya clickable, dan layar fitur
 * ditutup overlay penelan sentuh yang HANYA menutupi area konten fitur.
 * Panel D-pad dan daftar menu berada di luar overlay itu, jadi hit-test
 * panel tidak pernah tertutup (akar kegagalan pendekatan lama adalah
 * fokus Compose yang tidak pernah ada, bukan panelnya).
 *
 * Batasan jujur: dialog popup layar fitur tetap diketuk (jendela dialog
 * di atas overlay), kolom teks/terminal tidak bisa diketik dari D-pad,
 * dan kontrol halus di dalam layar fitur (slider, daftar aplikasi)
 * belum terdaftar sebagai item cursor; aksi utama + navigasi + keluar
 * tema semua bisa D-pad saja.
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
    var confirmItem by remember(route) { mutableStateOf<FlipperItem?>(null) }

    fun setStyle(style: Int) {
        ThemePrefs.style = style
        ThemePrefs.save(ctx)
    }
    fun refresh() = Store.refresh(ctx)

    val items = remember(route, Store.installed, Store.cfg, ThemePrefs.style, ThemePrefs.mode, ThemePrefs.accent, ThemePrefs.dynamicColor) {
        flipperItems(route, onRoute, ::setStyle, ::refresh, { mode ->
            ThemePrefs.mode = mode
            ThemePrefs.save(ctx)
        }) { ThemePrefs.save(ctx) }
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

    fun press(key: FlipperKey) {
        if (confirmItem != null && key == FlipperKey.Back) {
            confirmItem = null
            cursor = 0
            return
        }
        val current = activeItems.getOrNull(safeCursor)
        val adjust = current?.adjust
        val adjustHandled = adjust != null && (key == FlipperKey.Left || key == FlipperKey.Right)
        if (adjustHandled) adjust(if (key == FlipperKey.Left) -1 else 1)
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route, safeCursor), key, activeItems.size, adjustHandled
        )
        when (effect) {
            is FlipperEffect.Activate -> {
                val item = activeItems.getOrNull(effect.cursor) ?: return
                if (confirmItem == null && item.confirm != null) {
                    confirmItem = item
                    cursor = 0
                } else {
                    item.action()
                }
            }
            is FlipperEffect.RouteChanged -> onRoute(state.route)
            FlipperEffect.None -> cursor = state.cursor
        }
    }

    BackHandler { press(FlipperKey.Back) }

    // Pesan aplikasi tampil di LCD, bukan snackbar sentuh.
    val message = Store.message
    LaunchedEffect(message) {
        if (message != null) {
            delay(4000)
            if (Store.message == message) Store.message = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Header LCD: maskot pesut pink + judul + status nyata.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FlipperMascot(Modifier.size(48.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Mora Shield",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = ShellBlack,
                    maxLines = 1
                )
                Text(
                    title,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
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
        // Indikator tab: kiri/kanan mengganti tab ini.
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
                Modifier.fillMaxWidth().background(ShellBlack).padding(horizontal = 12.dp, vertical = 6.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = ShellLcd,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (route == 3 && confirmItem == null) {
            // Lainnya: daftar menu shell menggantikan daftar lama sepenuhnya.
            FlipperMenuList(activeItems, safeCursor, Modifier.weight(1f))
        } else {
            // Layar fitur/tab tetap terlihat (sentuh mati), aksi D-pad di bawahnya.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                ScreenContent(route) { onRoute(it) }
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
            Row(
                Modifier.fillMaxWidth().background(ShellBlack)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (confirmItem != null) "KONFIRMASI" else "MENU D-PAD",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = ShellLcd
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${safeCursor + 1}/${activeItems.size}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = ShellLcd
                )
            }
            FlipperMenuList(activeItems, safeCursor, Modifier.height(176.dp))
        }

        FlipperDpadPanel(
            label = (activeItems.getOrNull(safeCursor)?.label ?: title) +
                "  |  atas/bawah cursor, OK pilih, BACK kembali",
            onUp = { press(FlipperKey.Up) },
            onDown = { press(FlipperKey.Down) },
            onLeft = { press(FlipperKey.Left) },
            onRight = { press(FlipperKey.Right) },
            onOk = { press(FlipperKey.Ok) },
            onBack = { press(FlipperKey.Back) }
        )
    }
}

private sealed interface FlipperRow {
    data class Header(val title: String) : FlipperRow
    data class Entry(val itemIndex: Int, val item: FlipperItem) : FlipperRow
}

@Composable
private fun FlipperMenuList(items: List<FlipperItem>, cursor: Int, modifier: Modifier = Modifier) {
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
    saveTheme: () -> Unit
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
            shortcuts.mapIndexed { index, (label, target) ->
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
    saveTheme: () -> Unit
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
