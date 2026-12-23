package com.mora.shield

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val FlipperBody = Color(0xFFFF8A00)
private val FlipperPad = Color(0xFFFFB84D)
private val FlipperBlack = Color(0xFF111111)

/**
 * Panel D-pad fisik gaya Flipper, hanya tampil saat tema Flipper aktif
 * (menggantikan NavigationBar). Navigasi nyata ke semua opsi layar aktif:
 * arah memindah sorotan fokus, OK mengaktifkan kontrol tersorot, BACK
 * kembali, kiri/kanan di tepi ganti tab. Tahan arah = pengulangan
 * berakselerasi untuk gulir cepat. Tombol panel tidak ikut fokus agar
 * sorotan tidak pernah "hilang" ke panel. Ketuk layar tetap berfungsi.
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
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = FlipperBlack,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlipperMascot(Modifier.size(50.dp))
                PadButton(
                    description = "Kembali",
                    repeat = false,
                    onClick = onBack,
                    modifier = Modifier.size(width = 80.dp, height = 48.dp),
                    shape = RoundedCornerShape(24.dp),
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

@Composable
private fun DpadCross(
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit
) {
    Box(
        Modifier.size(140.dp)
            .clip(CircleShape)
            .background(FlipperBlack)
            .border(2.dp, FlipperBlack, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        DirectionButton(Icons.Filled.KeyboardArrowUp, "Atas", onUp, Modifier.align(Alignment.TopCenter).padding(top = 3.dp))
        DirectionButton(Icons.Filled.KeyboardArrowDown, "Bawah", onDown, Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp))
        DirectionButton(Icons.Filled.KeyboardArrowLeft, "Kiri", onLeft, Modifier.align(Alignment.CenterStart).padding(start = 3.dp))
        DirectionButton(Icons.Filled.KeyboardArrowRight, "Kanan", onRight, Modifier.align(Alignment.CenterEnd).padding(end = 3.dp))
        PadButton(
            description = "OK, pilih opsi tersorot",
            repeat = false,
            onClick = onOk,
            modifier = Modifier.align(Alignment.Center).size(52.dp),
            shape = CircleShape,
            idleColor = FlipperBody,
            border = true
        ) {
            Text("OK", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = FlipperBlack)
        }
    }
}

@Composable
private fun DirectionButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PadButton(
        description = description,
        repeat = true,
        onClick = onClick,
        modifier = modifier.size(48.dp),
        shape = CircleShape,
        idleColor = FlipperPad
    ) {
        Icon(icon, contentDescription = null, tint = FlipperBlack, modifier = Modifier.size(30.dp))
    }
}

/**
 * Tombol pad: tekan langsung bereaksi, tahan mengulang dengan jeda yang
 * makin pendek (380ms lalu 110ms turun ke 45ms) supaya daftar panjang
 * cepat digulir tapi tetap terkendali di sweet2. Skala pegas halus,
 * getar ringan, tanpa ripple/alokasi per frame.
 */
@Composable
private fun PadButton(
    description: String,
    repeat: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    idleColor: Color,
    border: Boolean = false,
    content: @Composable (pressed: Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "flipper-pad-scale"
    )
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .scale(scale)
            .clip(shape)
            .background(if (pressed) Color.White else idleColor)
            .then(if (border) Modifier.border(2.dp, FlipperBlack, shape) else Modifier)
            .focusProperties { canFocus = false }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { onClick(); true }
            }
            .pointerInput(repeat) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                        var job: Job? = null
                        if (repeat) {
                            job = scope.launch {
                                delay(380)
                                var interval = 110L
                                while (true) {
                                    onClick()
                                    delay(interval)
                                    if (interval > 45L) interval -= 13L
                                }
                            }
                        }
                        withTimeoutOrNull(10_000) { tryAwaitRelease() }
                        job?.cancel()
                        pressed = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        content(pressed)
    }
}
