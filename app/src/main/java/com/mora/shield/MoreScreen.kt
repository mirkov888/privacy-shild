package com.mora.shield

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal data class MoreEntry(val title: String, val subtitle: String, val icon: ImageVector, val route: Int)

/** Grup menu "Lainnya"; dipakai juga D-pad Flipper untuk urutan kursor. */
internal val MoreGroups: List<Pair<String, List<MoreEntry>>> = listOf(
        "Jaringan" to listOf(
            MoreEntry("Statistik Jaringan", "Riwayat penggunaan data total dan per aplikasi", Icons.Filled.DateRange, 10),
            MoreEntry("Jaringan & WiFi", "Kecepatan real-time, info koneksi WiFi/Ethernet, dan pengaturan WiFi", Icons.Filled.Share, 17)
        ),
        "Identitas" to listOf(
            MoreEntry("Lokasi per Aplikasi", "Profil lokasi statis, acak, radius, dan interval untuk tiap aplikasi", Icons.Filled.LocationOn, 13),
            MoreEntry("Identitas Perangkat per Aplikasi", "Profil kompatibilitas Manufacturer, Brand, Model, Device, dan Product per aplikasi", Icons.Filled.AccountBox, 14),
            MoreEntry("Mora Identity Studio", "Katalog profil Android, iOS, Windows, macOS, Linux dan pengujian User-Agent", Icons.Filled.Face, 16),
            MoreEntry("Kontrol Izin & Sensor per Aplikasi", "Izin sensitif, clipboard, sensor, aktivitas latar, dan firewall per aplikasi", Icons.Filled.CheckCircle, 15)
        ),
        "Sistem" to listOf(
            MoreEntry("Terminal", "Shell Android dan perintah root dalam halaman khusus", Icons.Filled.Build, 8),
            MoreEntry("Mora Core", "Registri aplikasi, konektor, kebijakan aplikasi, dan audit perintah", Icons.Filled.Star, 5),
            MoreEntry("Keamanan & Privasi", "Deteksi risiko jaringan, audit izin, sembunyikan/pulihkan aplikasi, dan ekspor laporan", Icons.Filled.Lock, 9),
            MoreEntry("Integrasi Modul v3.8", "Pengawas jaringan, audit izin, trafik, brankas, dan profil border/home", Icons.Filled.AddCircle, 11),
            MoreEntry("Kontrol aplikasi", "Bekukan dan aktifkan kembali aplikasi pihak ketiga secara individual", Icons.Filled.Menu, 12),
            MoreEntry("Manajer Modul", "Pasang, aktifkan, nonaktifkan, dan hapus modul KernelSU/Magisk/APatch", Icons.Filled.Add, 20),
            MoreEntry("Pusat Sistem", "Baterai/thermal, editor properti, service init, backup konfigurasi root", Icons.Filled.Info, 22),
            MoreEntry("Sistem Kedua (DSU)", "Coba GSI/custom ROM lain tanpa menghapus ROM utama + pengecek virtualisasi", Icons.Filled.Star, 23),
            MoreEntry("Flash & Recovery", "Flash image ke partisi HP ini, backup partisi, pasang zip lewat recovery, menu reboot", Icons.Filled.Build, 24),
            MoreEntry("Fastboot via OTG", "Flash HP lain lewat kabel OTG dalam mode fastboot (gaya Bugjaeger)", Icons.Filled.Share, 25),
            MoreEntry("Linux (chroot)", "Jalankan distro Linux (Debian/Ubuntu/Alpine/Arch) di HP ini lewat chroot + SSH/VNC", Icons.Filled.PlayArrow, 26),
            MoreEntry("Kernel Mora", "Status nyata Kernel Mora: stack protector, audio kernel, ZRAM, dan modul Shield/Optimize/Audio", Icons.Filled.Lock, 43),
            MoreEntry("DevShell", "Shell pengembang root: preset diagnostik kernel/ZRAM/modul/Shield/log + perintah manual", Icons.Filled.Build, 44),
            MoreEntry("Kali NetHunter", "Rootfs Kali resmi Generic arm64 di chroot: install minimal/full, status tools nyata, preset + perintah manual", Icons.Filled.Lock, 45),
            MoreEntry("Kernel & Performa", "Tuning CPU/GPU/ZRAM/VM, refresh rate, dan profil Hemat/Seimbang/Performa", Icons.Filled.Build, 27),
            MoreEntry("Game Space", "Daftar game dengan mode Performa sekali ketuk", Icons.Filled.PlayArrow, 28),
            MoreEntry("Log Sistem", "Penampil logcat dan dmesg untuk diagnosis", Icons.Filled.List, 29),
            MoreEntry("Peluncur Aktivitas", "Buka aktivitas apa pun dari aplikasi terpasang lewat root", Icons.Filled.Menu, 30),
            MoreEntry("Mirror Layar", "Tampilkan layar HP di PC Linux/Windows via scrcpy atau browser", Icons.Filled.Share, 31),
            MoreEntry("Dexopt per Aplikasi", "Kompilasi kode aplikasi pilihan dengan filter ART (verify/speed-profile/speed)", Icons.Filled.Build, 32),
            MoreEntry("Mode Pengembang", "Screenshot tidak hitam, refresh rate maksimum 120 Hz, salin log & info build", Icons.Filled.Build, 33),
            MoreEntry("Browser Privasi", "Browser tanpa riwayat: blokir pelacak, cookie pihak ketiga mati, data dibersihkan saat keluar", Icons.Filled.Lock, 35),
            MoreEntry("Ekstensi Browser", "Kelola ekstensi GeckoView (uBlock Origin dll.), cari & pasang dari AMO resmi", Icons.Filled.Star, 36),
            MoreEntry("Backup Aplikasi", "Cadangkan APK + data aplikasi lewat root, pulihkan kapan pun (mis. setelah ganti ROM)", Icons.Filled.Refresh, 37),
            MoreEntry("Firewall per Aplikasi", "Blokir akses WiFi / data seluler per aplikasi lewat iptables", Icons.Filled.Lock, 38),
            MoreEntry("Ad-blocker Hosts", "Blokir iklan & pelacak se-sistem lewat file hosts systemless + whitelist", Icons.Filled.List, 39),
            MoreEntry("Server & Bot", "Self-hosting & bot di chroot Linux: File Browser, Syncthing, tunnel publik, bot Telegram, autostart", Icons.Filled.PlayArrow, 41),
            MoreEntry("Pengunduh", "Unduh video/audio dari YouTube, TikTok, IG, FB, YT Music & 1800+ situs (yt-dlp)", Icons.Filled.PlayArrow, 42),
            MoreEntry("Alat", "Diagnostik, pemantauan layar, Kernel Manager, dan utilitas", Icons.Filled.List, 6)
        ),
        "Audio" to listOf(
            MoreEntry("Mora Audio", "Kontrol modul Mora Audio Suite: mode dengar, bass, AutoEQ, codec, convolver", Icons.Filled.PlayArrow, 19),
            MoreEntry("Pemutar Musik", "Putar musik lokal dari folder Music/Download dengan EQ 5-band + pemutaran latar", Icons.Filled.PlayArrow, 40)
        ),
        "Umum" to listOf(
            MoreEntry("Asisten AI", "Terjemah, penjelasan, dan chat dengan Gemini (kunci API sendiri)", Icons.Filled.Create, 18),
            MoreEntry("Pengaturan", "Preferensi aplikasi, keamanan, dan konfigurasi modul", Icons.Filled.Settings, 4)
        )
    )

@Composable
fun MoreScreen(onSelect: (Int) -> Unit, flipperCursor: Int = -1) {
    val groups = MoreGroups
    val listState = rememberLazyListState()
    // Indeks item LazyColumn untuk tiap entri datar (header intro + header grup).
    val lazyIndexOfEntry = buildList {
        var lazy = 1
        groups.forEach { (_, entries) ->
            lazy += 1
            entries.forEach { add(lazy); lazy += 1 }
        }
    }
    LaunchedEffect(flipperCursor) {
        if (flipperCursor in lazyIndexOfEntry.indices) {
            listState.animateScrollToItem(lazyIndexOfEntry[flipperCursor])
        }
    }
    val flatEntries = groups.flatMap { it.second }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                Text("Pusat fitur", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Fitur lanjutan dipisahkan agar navigasi utama tetap ringkas.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        groups.forEach { (groupTitle, entries) ->
            item(key = "header-$groupTitle") { SectionHeader(groupTitle) }
            items(entries, key = { it.route }) { entry ->
                val index = flatEntries.indexOfFirst { it.route == entry.route }
                NavRow(
                    entry.icon, entry.title, entry.subtitle,
                    locked = (entry.route == 11 && !Store.installed) || (entry.route == 19 && !Store.audioInstalled),
                    selected = index == flipperCursor
                ) { onSelect(entry.route) }
            }
        }
    }
}
