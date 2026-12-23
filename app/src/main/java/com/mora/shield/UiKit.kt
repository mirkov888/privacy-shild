package com.mora.shield

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// =====================================================
// UiKit — komponen bersama Mora Shield.
// Semua layar memakai komponen ini agar tampilan seragam:
// kartu 20dp, padding 16dp, jarak antar elemen 8dp.
// =====================================================

/** Kartu standar Mora Shield. */
@Composable
fun MoraCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    accent: Boolean = false,
    selected: Boolean = false,
    content: @Composable () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val base = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
    val shape = MaterialTheme.shapes.medium
    val glass = ThemePrefs.style == ThemePrefs.STYLE_GLASS
    val flipper = ThemePrefs.style == ThemePrefs.STYLE_FLIPPER
    val flipperFocused = flipper && focused && onClick != null
    val colors = CardDefaults.cardColors(
        containerColor = when {
            // Sorotan kursor D-pad Flipper: hitam, teks oranye (di NavRow).
            flipperFocused -> Color(0xFFFFE3B3)
            flipper && selected -> Color(0xFF111111)
            flipper && accent -> Color(0xFFFF8A00)
            flipper -> Color(0xFFFFC978)
            accent -> MaterialTheme.colorScheme.primaryContainer
            glass -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        }
    )
    val border = when {
        flipper -> BorderStroke(if (flipperFocused) 3.dp else if (accent || selected) 2.dp else 1.dp, Color(0xFF111111))
        glass -> BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f))
        else -> null
    }
    if (onClick != null) {
        // Card(onClick) memberi role Button agar TalkBack mengumumkan kartu sebagai tombol.
        Card(onClick = onClick, modifier = base, shape = shape, colors = colors, border = border) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    } else {
        Card(modifier = base, shape = shape, colors = colors, border = border) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

/** Judul seksi dengan subjudul opsional. */
@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Baris label–nilai untuk info koneksi/perangkat. */
@Composable
fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(110.dp)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** Daftar pasangan label–nilai dengan garis pemisah di antaranya. */
@Composable
fun InfoList(rows: List<Pair<String, String>>) {
    Column {
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            InfoRow(label, value)
        }
    }
}

/** Kotak statistik kecil: nilai besar di atas, label di bawah.
 *  Bila [flat] true, dirender tanpa kartu agar tidak ada kartu-di-dalam-kartu. */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null, flat: Boolean = false) {
    if (flat) {
        Column(
            modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = valueColor ?: Color.Unspecified
            )
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = valueColor ?: Color.Unspecified
            )
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Chip status kecil (mis. jalur koneksi, status modul). */
@Composable
fun StatusChip(text: String, container: Color = MaterialTheme.colorScheme.primaryContainer, content: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    Card(shape = RoundedCornerShape(50), colors = CardDefaults.cardColors(containerColor = container)) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** Baris daftar yang bisa diklik: ikon, judul, subjudul, chevron. */
@Composable
fun NavRow(icon: ImageVector, title: String, subtitle: String, locked: Boolean = false, selected: Boolean = false, onClick: () -> Unit) {
    val flipperSelected = selected && ThemePrefs.style == ThemePrefs.STYLE_FLIPPER
    val mainColor = if (flipperSelected) Color(0xFFFFB84D) else Color.Unspecified
    val subColor = if (flipperSelected) Color(0xFFFFC978) else MaterialTheme.colorScheme.onSurfaceVariant
    MoraCard(onClick = onClick, selected = selected) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                icon, contentDescription = null,
                tint = if (flipperSelected) Color(0xFFFFB84D) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    (if (flipperSelected) "> " else "") + title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = mainColor
                )
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subColor, maxLines = 2)
            }
            if (locked) {
                Icon(Icons.Filled.Lock, contentDescription = "Terkunci — modul tidak terpasang",
                    tint = subColor, modifier = Modifier.size(22.dp))
            } else {
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = subColor)
            }
        }
    }
}

/** Layar terkunci: modul pendukung tidak terpasang di root manager. */
@Composable
fun LockedModuleCard(moduleName: String, onOpenManager: () -> Unit, onRetry: (() -> Unit)? = null) {
    MoraCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = "Terkunci",
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Fitur terkunci", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Modul $moduleName tidak terpasang di root manager. Pasang modulnya lalu reboot untuk mengaktifkan fitur ini.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenManager) { Text("Buka Manajer Modul") }
            if (onRetry != null) OutlinedButton(onClick = onRetry) { Text("Coba lagi") }
        }
    }
}

/** Pemberitahuan ringkas: sebagian fitur layar ini butuh modul. */
@Composable
fun LockedModuleNotice(moduleName: String, feature: String) {
    MoraCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = "Terkunci",
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Text(
                "$feature butuh modul $moduleName yang belum terpasang. Fitur lain di layar ini tetap bisa dipakai.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Pesan kosong/status yang tenang di tengah area. */
@Composable
fun EmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    )
}

/** Pemisah vertikal standar antar seksi. */
@Composable
fun SectionSpacer() {
    Spacer(Modifier.height(4.dp))
}
