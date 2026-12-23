package com.mora.shield

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val FlipperBody = Color(0xFFFF8A00)
private val FlipperPad = Color(0xFFFFB84D)
private val FlipperBlack = Color(0xFF111111)

/**
 * Panel D-pad fisik gaya Flipper, hanya tampil saat tema Flipper aktif
 * (menggantikan NavigationBar). Navigasi nyata:
 * atas/bawah pindah sorotan menu, OK membuka, BACK kembali,
 * kiri/kanan ganti tab utama. Ketuk layar tetap berfungsi seperti biasa.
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
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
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
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FlipperMascot(Modifier.size(56.dp))
                BackButton(onBack)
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
        Modifier.size(148.dp)
            .clip(CircleShape)
            .background(FlipperBlack)
            .border(2.dp, FlipperBlack, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        DirectionButton(Icons.Filled.KeyboardArrowUp, "Atas", onUp, Modifier.align(Alignment.TopCenter).padding(top = 4.dp))
        DirectionButton(Icons.Filled.KeyboardArrowDown, "Bawah", onDown, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
        DirectionButton(Icons.Filled.KeyboardArrowLeft, "Kiri", onLeft, Modifier.align(Alignment.CenterStart).padding(start = 4.dp))
        DirectionButton(Icons.Filled.KeyboardArrowRight, "Kanan", onRight, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp))
        OkButton(onOk, Modifier.align(Alignment.Center))
    }
}

@Composable
private fun DirectionButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.size(46.dp)
            .clip(CircleShape)
            .background(if (pressed) Color.White else FlipperPad)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = FlipperBlack, modifier = Modifier.size(30.dp))
    }
}

@Composable
private fun OkButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.size(54.dp)
            .clip(CircleShape)
            .background(if (pressed) Color.White else FlipperBody)
            .border(2.dp, FlipperBlack, CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text("OK", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = FlipperBlack)
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(width = 76.dp, height = 46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(if (pressed) Color.White else FlipperBlack)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            "BACK",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (pressed) FlipperBlack else FlipperPad
        )
    }
}
