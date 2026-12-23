package com.mora.shield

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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import android.view.SoundEffectConstants
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FlipperBody = Color(0xFFFF8A00)
private val FlipperPad = Color(0xFFFFB84D)
private val FlipperBlack = Color(0xFF111111)
private val FlipperPressed = Color(0xFFFFE3B3)

/**
 * Panel D-pad Flipper (desain ulang v3.14.3).
 *
 * Perbaikan dari v3.14.2:
 * - Layout salib grid 3x3 tanpa tumpang tindih tombol (sebelumnya tombol
 *   arah menimpa OK ±7dp, ketukan dekat tengah sering salah sasaran).
 * - Callback selalu terbaru (rememberUpdatedState): sebelumnya lambda
 *   lama tertangkap pointerInput sehingga BACK/kiri/kanan memakai tab
 *   lama dan terasa "tombol rusak".
 * - Pengulangan tahan arah dibatalkan saat jari lepas/geser keluar dan
 *   temponya lebih terkendali (400ms, lalu 150ms turun ke 75ms) agar
 *   fokus+scroll tidak jank di sweet2.
 * - Tanpa animasi pegas per tombol: hanya ganti warna saat ditekan,
 *   ringan dan respons seketika.
 * - Tombol panel tidak ikut fokus Compose, sorotan tidak hilang ke panel.
 */
@Composable
fun FlipperDpadPanel(
    label: String,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(FlipperBody)
            .border(width = 2.dp, color = FlipperBlack)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(FlipperBlack)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = FlipperBlack,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FlipperMascot(Modifier.size(56.dp))
                Spacer(Modifier.height(6.dp))
                PadButton(
                    description = "Kembali",
                    repeat = false,
                    onClick = onBack,
                    modifier = Modifier.size(width = 100.dp, height = 56.dp),
                    shape = RoundedCornerShape(26.dp),
                    idleColor = FlipperBlack
                ) { pressed ->
                    Text(
                        "BACK",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (pressed) FlipperBlack else FlipperPad
                    )
                }
            }
            DpadCross(onUp, onDown, onLeft, onRight, onOk)
        }
    }
}

/** Salib D-pad grid 3x3: tiap tombol sel sendiri, tidak ada overlap. */
@Composable
private fun DpadCross(
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit
) {
    val cell = 56.dp
    Column(
        Modifier.clip(RoundedCornerShape(28.dp))
            .background(FlipperBlack)
            .border(2.dp, FlipperBlack, RoundedCornerShape(28.dp))
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Spacer(Modifier.size(cell))
            DirectionButton(Icons.Filled.KeyboardArrowUp, "Atas", onUp, Modifier.size(cell))
            Spacer(Modifier.size(cell))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DirectionButton(Icons.Filled.KeyboardArrowLeft, "Kiri", onLeft, Modifier.size(cell))
            PadButton(
                description = "OK, pilih opsi tersorot",
                repeat = false,
                onClick = onOk,
                modifier = Modifier.size(cell),
                shape = CircleShape,
                idleColor = FlipperBody,
                border = true
            ) {
                Text("OK", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = FlipperBlack)
            }
            DirectionButton(Icons.Filled.KeyboardArrowRight, "Kanan", onRight, Modifier.size(cell))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Spacer(Modifier.size(cell))
            DirectionButton(Icons.Filled.KeyboardArrowDown, "Bawah", onDown, Modifier.size(cell))
            Spacer(Modifier.size(cell))
        }
    }
}

@Composable
private fun DirectionButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PadButton(
        description = description,
        repeat = true,
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        idleColor = FlipperPad
    ) {
        Icon(icon, contentDescription = null, tint = FlipperBlack, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun PadButton(
    description: String,
    repeat: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape,
    idleColor: Color,
    border: Boolean = false,
    content: @Composable (pressed: Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val currentOnClick by rememberUpdatedState(onClick)
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    Box(
        modifier
            .clip(shape)
            .background(if (pressed) FlipperPressed else idleColor)
            .then(if (border) Modifier.border(2.dp, FlipperBlack, shape) else Modifier)
            .focusProperties { canFocus = false }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { currentOnClick(); true }
            }
            .pointerInput(repeat) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        // Haptic tegas + suara clicky tombol fisik Flipper.
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        view.playSoundEffect(SoundEffectConstants.CLICK)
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
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            view.playSoundEffect(SoundEffectConstants.CLICK)
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        content(pressed)
    }
}
