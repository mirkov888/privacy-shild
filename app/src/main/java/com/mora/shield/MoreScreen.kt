package com.mora.shield

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private data class MoreEntry(val title: String, val subtitle: String, val symbol: String, val route: Int)

@Composable
fun MoreScreen(onSelect: (Int) -> Unit) {
    val entries = listOf(
        MoreEntry("Terminal", "Shell Android dan perintah root dalam halaman khusus", "⌁", 8),
        MoreEntry("Pengaturan", "Preferensi aplikasi, keamanan, dan konfigurasi modul", "⚙", 4),
        MoreEntry("Mora Core", "App Registry, konektor, kebijakan aplikasi, dan audit perintah", "◈", 5),
        MoreEntry("Keamanan & Privasi", "Deteksi risiko jaringan, audit izin, sembunyikan/pulihkan aplikasi, dan ekspor laporan", "🛡", 9),
        MoreEntry("Statistik Jaringan", "Riwayat penggunaan data total dan per aplikasi", "⇅", 10),
        MoreEntry("Jaringan & WiFi", "Kecepatan real-time, info koneksi WiFi/Ethernet, dan pengaturan WiFi", "≋", 17),
        MoreEntry("Integrasi Modul v3.8", "Pengawas jaringan, audit izin, trafik, brankas, dan profil border/home", "◉", 11),
        MoreEntry("Kontrol aplikasi", "Bekukan dan aktifkan kembali aplikasi pihak ketiga secara individual", "◫", 12),
        MoreEntry("Per-App Location", "Profil lokasi statis, random, radius, dan interval untuk tiap aplikasi", "⌖", 13),
        MoreEntry("Per-App Device Identity", "Profil kompatibilitas Manufacturer, Brand, Model, Device, dan Product per aplikasi", "◉", 14),
        MoreEntry("Mora Identity Studio", "Katalog profil Android, iOS, Windows, macOS, Linux dan pengujian User-Agent", "◎", 16),
        MoreEntry("Per-App Permission & Sensor Control", "Izin sensitif, clipboard, sensor, aktivitas latar, dan firewall per aplikasi", "⛨", 15),
        MoreEntry("Alat", "Diagnostik, pemantauan layar, Kernel Manager, dan utilitas", "⌘", 6)
    )
    LazyColumn(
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
        items(entries, key = { it.route }) { entry ->
            NavRow(entry.symbol, entry.title, entry.subtitle) { onSelect(entry.route) }
        }
    }
}
