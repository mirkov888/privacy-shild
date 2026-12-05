package com.mora.shield

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

// Ikon kustom browser (tidak ada di material-icons-core).

/** Ikon layar penuh (panah keluar ke empat sudut). */
val FullscreenIcon: ImageVector = ImageVector.Builder(
    name = "Fullscreen",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(7f, 14f); lineTo(5f, 14f); lineTo(5f, 19f); lineTo(10f, 19f); lineTo(10f, 17f); lineTo(7f, 17f); close()
        moveTo(5f, 10f); lineTo(7f, 10f); lineTo(7f, 7f); lineTo(10f, 7f); lineTo(10f, 5f); lineTo(5f, 5f); close()
        moveTo(17f, 17f); lineTo(14f, 17f); lineTo(14f, 19f); lineTo(19f, 19f); lineTo(19f, 14f); lineTo(17f, 14f); close()
        moveTo(14f, 5f); lineTo(14f, 7f); lineTo(17f, 7f); lineTo(17f, 10f); lineTo(19f, 10f); lineTo(19f, 5f); close()
    }
}.build()

/** Ikon keluar layar penuh (panah masuk dari empat sudut). */
val FullscreenExitIcon: ImageVector = ImageVector.Builder(
    name = "FullscreenExit",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(5f, 16f); lineTo(8f, 16f); lineTo(8f, 19f); lineTo(10f, 19f); lineTo(10f, 14f); lineTo(5f, 14f); close()
        moveTo(8f, 8f); lineTo(5f, 8f); lineTo(5f, 10f); lineTo(10f, 10f); lineTo(10f, 5f); lineTo(8f, 5f); close()
        moveTo(14f, 19f); lineTo(16f, 19f); lineTo(16f, 16f); lineTo(19f, 16f); lineTo(19f, 14f); lineTo(14f, 14f); close()
        moveTo(16f, 8f); lineTo(16f, 5f); lineTo(14f, 5f); lineTo(14f, 10f); lineTo(19f, 10f); lineTo(19f, 8f); close()
    }
}.build()

/** Ikon ekstensi (potongan puzzle). */
val ExtensionIcon: ImageVector = ImageVector.Builder(
    name = "Extension",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(20.5f, 11f)
        lineTo(19f, 11f); lineTo(19f, 7f)
        curveTo(19f, 5.9f, 18.1f, 5f, 17f, 5f)
        lineTo(13f, 5f); lineTo(13f, 3.5f)
        curveTo(13f, 2.12f, 11.88f, 1f, 10.5f, 1f)
        curveTo(9.12f, 1f, 8f, 2.12f, 8f, 3.5f)
        lineTo(8f, 5f); lineTo(4f, 5f)
        curveTo(2.9f, 5f, 2f, 5.9f, 2f, 7f)
        lineTo(2f, 10.5f); lineTo(1.5f, 10.5f)
        curveTo(0.67f, 10.5f, 0f, 11.17f, 0f, 12f)
        curveTo(0f, 12.83f, 0.67f, 13.5f, 1.5f, 13.5f)
        lineTo(3f, 13.5f); lineTo(3f, 17.5f)
        curveTo(3f, 18.6f, 3.9f, 19.5f, 5f, 19.5f)
        lineTo(8.5f, 19.5f); lineTo(8.5f, 21f)
        curveTo(8.5f, 22.38f, 9.62f, 23.5f, 11f, 23.5f)
        curveTo(12.38f, 23.5f, 13.5f, 22.38f, 13.5f, 21f)
        lineTo(13.5f, 19f); lineTo(17f, 19f)
        curveTo(18.1f, 19f, 19f, 18.1f, 19f, 17f)
        lineTo(19f, 13f); lineTo(20.5f, 13f)
        curveTo(21.33f, 13f, 22f, 12.33f, 22f, 11.5f)
        curveTo(22f, 10.67f, 21.33f, 11f, 20.5f, 11f)
        close()
    }
}.build()
