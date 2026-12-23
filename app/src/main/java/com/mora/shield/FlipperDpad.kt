package com.mora.shield

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BodyOrange = Color(0xFFFF8A00)
private val BodyDeep = Color(0xFFE56F00)
private val PadLight = Color(0xFFFFC978)
private val PadMid = Color(0xFFFFB84D)
private val PadDark = Color(0xFFF59A23)
private val Ink = Color(0xFF161006)
private val PressedFace = Color(0xFFFFE3B3)

/**
 * Umpan balik tombol Flipper yang pasti terasa (v3.14.6).
 *
 * Audit v3.14.5 di HP user: haptic dan clicky TIDAK ada sama sekali.
 * Jalur lama LocalHapticFeedback.performHapticFeedback +
 * View.playSoundEffect(CLICK) bergantung setting sistem (haptic
 * feedback dan suara sentuh): bila keduanya mati di ROM, tombol
 * terasa bisu walau callback tekan jalan (cursor bergerak).
 *
 * Jalur baru tidak tergantung setting itu:
 * - Vibrator langsung (izin normal VIBRATE di manifest), amplitudo
 *   eksplisit per jenis tombol.
 * - Nada sintetis ToneGenerator di stream musik, pendek (35-70ms),
 *   volume wajar, beda nada tekan/lepas/OK/BACK/utilitas.
 * Saklar mati: Pengaturan D-pad > "Getar + suara tombol".
 */
enum class FlipperFeedbackKind { Direction, Ok, Back, Utility, Release }

object FlipperFeedback {
    private var tone: ToneGenerator? = null

    fun press(ctx: Context, kind: FlipperFeedbackKind) {
        if (!ThemePrefs.flipperFeedback) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                val effect = when (kind) {
                    FlipperFeedbackKind.Ok ->
                        VibrationEffect.createWaveform(longArrayOf(0, 16, 35, 22), intArrayOf(0, 190, 0, 230), -1)
                    FlipperFeedbackKind.Back ->
                        VibrationEffect.createOneShot(26, 210)
                    FlipperFeedbackKind.Release ->
                        VibrationEffect.createOneShot(9, 80)
                    FlipperFeedbackKind.Utility ->
                        VibrationEffect.createOneShot(14, 150)
                    FlipperFeedbackKind.Direction ->
                        VibrationEffect.createOneShot(16, 175)
                }
                vibrator.vibrate(effect)
            }
        } catch (_: Exception) {
            // Getar gagal tidak boleh mengganggu navigasi.
        }
        try {
            val generator = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 55).also { tone = it }
            val (toneType, durationMs) = when (kind) {
                FlipperFeedbackKind.Direction -> ToneGenerator.TONE_PROP_BEEP to 35
                FlipperFeedbackKind.Ok -> ToneGenerator.TONE_PROP_ACK to 70
                FlipperFeedbackKind.Back -> ToneGenerator.TONE_PROP_NACK to 60
                FlipperFeedbackKind.Utility -> ToneGenerator.TONE_PROP_BEEP2 to 45
                FlipperFeedbackKind.Release -> ToneGenerator.TONE_PROP_BEEP to 22
            }
            generator.startTone(toneType, durationMs)
        } catch (_: Exception) {
            tone = null
        }
    }
}

/**
 * Panel hardware Flipper (v3.14.6): tombol berbevel dengan bayangan,
 * ring, label kecil, keadaan tertekan terlihat masuk (bayangan hilang,
 * muka turun 2dp, warna terang). Salib D-pad menyatu dalam satu pelat
 * hitam, bukan lingkaran datar terpisah.
 *
 * Tombol utilitas baru, hanya yang berguna:
 * - MENU: lompat ke daftar semua menu (Lainnya) dari mana pun.
 * - REFRESH: muat ulang status root/modul dan isi layar.
 * - PAGE: daftar lompat 8 item; layar fitur ganti mode baca/aksi.
 */
@Composable
fun FlipperDpadPanel(
    statusLabel: String,
    hint: String,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    onBack: () -> Unit,
    onMenu: () -> Unit,
    onRefresh: () -> Unit,
    onPage: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(BodyOrange, BodyDeep)))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        // Strip status: LED + label pendek + petunjuk, tidak terpotong.
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Ink)
                .border(1.dp, Color(0xFF3A2A12), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF7CFC9A)))
            Spacer(Modifier.width(8.dp))
            Text(
                statusLabel,
                Modifier.weight(1f),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = PadLight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                hint,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = PadMid,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UtilityButton("MENU", "Menu, semua daftar fitur", onMenu, Modifier.weight(1f))
            UtilityButton("REFRESH", "Muat ulang status dan layar", onRefresh, Modifier.weight(1f))
            UtilityButton("PAGE", "Lompat halaman atau mode baca aksi", onPage, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FlipperMascot(Modifier.size(52.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    "PESUT MORA",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 8.sp,
                    color = Ink
                )
                Spacer(Modifier.height(6.dp))
                HardwareButton(
                    description = "Kembali",
                    kind = FlipperFeedbackKind.Back,
                    repeat = false,
                    onClick = onBack,
                    modifier = Modifier.size(width = 104.dp, height = 52.dp),
                    shape = RoundedCornerShape(24.dp),
                    dark = true
                ) { pressed ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "BACK",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = if (pressed) Ink else PadLight
                        )
                        Text(
                            "kembali",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 8.sp,
                            color = if (pressed) Ink else PadMid
                        )
                    }
                }
            }
            DpadCross(onUp, onDown, onLeft, onRight, onOk)
        }
    }
}

@Composable
private fun UtilityButton(label: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    HardwareButton(
        description = description,
        kind = FlipperFeedbackKind.Utility,
        repeat = false,
        onClick = onClick,
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(12.dp),
        dark = false
    ) {
        Text(
            label,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = Ink,
            textAlign = TextAlign.Center
        )
    }
}

/** Salib menyatu: satu pelat hitam, lengan oranye berbevel, OK ber-ring. */
@Composable
private fun DpadCross(
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit
) {
    val cell = 54.dp
    Column(
        Modifier
            .shadow(8.dp, RoundedCornerShape(30.dp))
            .clip(RoundedCornerShape(30.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF2A2118), Ink)))
            .border(2.dp, Color(0xFF4A3517), RoundedCornerShape(30.dp))
            .padding(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row {
            Spacer(Modifier.size(cell))
            DirectionButton(
                Icons.Filled.KeyboardArrowUp, "Atas", onUp,
                Modifier.size(cell), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            )
            Spacer(Modifier.size(cell))
        }
        Row {
            DirectionButton(
                Icons.Filled.KeyboardArrowLeft, "Kiri", onLeft,
                Modifier.size(cell), RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
            )
            // OK: ring hitam tebal + muka oranye tua, tertekan masuk.
            Box(
                Modifier.size(cell).clip(CircleShape).background(Ink)
                    .border(2.dp, Color(0xFF4A3517), CircleShape)
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                HardwareButton(
                    description = "OK, pilih opsi tersorot",
                    kind = FlipperFeedbackKind.Ok,
                    repeat = false,
                    onClick = onOk,
                    modifier = Modifier.size(cell - 8.dp),
                    shape = CircleShape,
                    dark = false,
                    strong = true
                ) {
                    Text(
                        "OK",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Ink
                    )
                }
            }
            DirectionButton(
                Icons.Filled.KeyboardArrowRight, "Kanan", onRight,
                Modifier.size(cell), RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp)
            )
        }
        Row {
            Spacer(Modifier.size(cell))
            DirectionButton(
                Icons.Filled.KeyboardArrowDown, "Bawah", onDown,
                Modifier.size(cell), RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
            )
            Spacer(Modifier.size(cell))
        }
    }
}

@Composable
private fun DirectionButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape
) {
    HardwareButton(
        description = description,
        kind = FlipperFeedbackKind.Direction,
        repeat = true,
        onClick = onClick,
        modifier = modifier,
        shape = shape,
        dark = false
    ) {
        // Panah terukir: bayangan terang di bawah ikon gelap.
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon, contentDescription = null,
                tint = Color(0xFFFFE9C4),
                modifier = Modifier.size(34.dp).offset(y = 1.5.dp)
            )
            Icon(icon, contentDescription = null, tint = Ink, modifier = Modifier.size(34.dp))
        }
    }
}

/**
 * Tombol hardware: muka gradien bevel, garis terang atas, bayangan
 * bawah; ditekan = bayangan hilang, muka turun, warna terang.
 * Umpan balik lewat [FlipperFeedback], bukan setting suara sistem.
 */
@Composable
private fun HardwareButton(
    description: String,
    kind: FlipperFeedbackKind,
    repeat: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape,
    dark: Boolean,
    strong: Boolean = false,
    content: @Composable (pressed: Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val currentOnClick by rememberUpdatedState(onClick)
    val ctx = LocalContext.current
    val face = when {
        pressed -> Brush.verticalGradient(listOf(PressedFace, PadLight))
        dark -> Brush.verticalGradient(listOf(Color(0xFF33281A), Ink))
        strong -> Brush.verticalGradient(listOf(PadMid, BodyOrange))
        else -> Brush.verticalGradient(listOf(PadLight, PadMid, PadDark))
    }
    Box(
        modifier
            .offset(y = if (pressed) 2.dp else 0.dp)
            .shadow(if (pressed) 1.dp else 6.dp, shape)
            .clip(shape)
            .background(face)
            .border(1.5.dp, Ink, shape)
            .focusProperties { canFocus = false }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { currentOnClick(); true }
            }
            .pointerInput(repeat, kind) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        FlipperFeedback.press(ctx, kind)
                        currentOnClick()
                        try {
                            if (repeat) {
                                coroutineScope {
                                    val job: Job = launch {
                                        delay(400)
                                        var interval = 150L
                                        while (true) {
                                            currentOnClick()
                                            delay(interval)
                                            if (interval > 75L) interval -= 15L
                                        }
                                    }
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        job.cancel()
                                    }
                                }
                            } else {
                                tryAwaitRelease()
                            }
                        } finally {
                            pressed = false
                            FlipperFeedback.press(ctx, FlipperFeedbackKind.Release)
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        content(pressed)
    }
}
