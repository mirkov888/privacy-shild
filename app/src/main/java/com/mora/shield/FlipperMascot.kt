package com.mora.shield

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * Maskot tema Flipper: pesut pink berkepala bulat tumpul, sirip punggung kecil,
 * sirip dada, dan ekor bercabang. Digambar vektor agar tajam di semua ukuran.
 */
@Composable
fun FlipperMascot(modifier: Modifier = Modifier) {
    val pink = Color(0xFFFF9EBB)
    val pinkDark = Color(0xFFF06A9B)
    val belly = Color(0xFFFFD3E0)
    val ink = Color(0xFF111111)
    Canvas(modifier.semantics { contentDescription = "Maskot pesut pink Mora" }) {
        val w = size.width
        val h = size.height
        fun x(v: Float) = v * w
        fun y(v: Float) = v * h
        val outline = Stroke(width = w * 0.035f, cap = StrokeCap.Round)

        // Ekor bercabang di kanan.
        val tail = Path().apply {
            moveTo(x(0.76f), y(0.48f))
            cubicTo(x(0.84f), y(0.34f), x(0.92f), y(0.28f), x(0.98f), y(0.30f))
            cubicTo(x(0.94f), y(0.42f), x(0.92f), y(0.48f), x(0.90f), y(0.52f))
            cubicTo(x(0.94f), y(0.58f), x(0.96f), y(0.66f), x(0.97f), y(0.74f))
            cubicTo(x(0.88f), y(0.72f), x(0.81f), y(0.64f), x(0.76f), y(0.58f))
            close()
        }
        drawPath(tail, pinkDark)
        drawPath(tail, ink, style = outline)

        // Sirip punggung kecil khas pesut.
        val dorsal = Path().apply {
            moveTo(x(0.52f), y(0.24f))
            cubicTo(x(0.57f), y(0.17f), x(0.63f), y(0.16f), x(0.67f), y(0.20f))
            cubicTo(x(0.65f), y(0.24f), x(0.60f), y(0.28f), x(0.55f), y(0.29f))
            close()
        }
        drawPath(dorsal, pinkDark)
        drawPath(dorsal, ink, style = outline)

        // Badan: kepala bulat tumpul di kiri, punggung melengkung ke ekor.
        val body = Path().apply {
            moveTo(x(0.08f), y(0.52f))
            cubicTo(x(0.08f), y(0.32f), x(0.22f), y(0.20f), x(0.38f), y(0.20f))
            cubicTo(x(0.56f), y(0.20f), x(0.72f), y(0.34f), x(0.80f), y(0.50f))
            cubicTo(x(0.72f), y(0.68f), x(0.56f), y(0.80f), x(0.38f), y(0.80f))
            cubicTo(x(0.20f), y(0.80f), x(0.08f), y(0.68f), x(0.08f), y(0.52f))
            close()
        }
        drawPath(body, pink)
        drawPath(body, ink, style = outline)

        // Perut lebih terang.
        val bellyPath = Path().apply {
            moveTo(x(0.16f), y(0.62f))
            cubicTo(x(0.28f), y(0.74f), x(0.52f), y(0.76f), x(0.68f), y(0.62f))
            cubicTo(x(0.56f), y(0.80f), x(0.30f), y(0.82f), x(0.16f), y(0.62f))
            close()
        }
        drawPath(bellyPath, belly)

        // Sirip dada.
        val flipper = Path().apply {
            moveTo(x(0.40f), y(0.62f))
            cubicTo(x(0.47f), y(0.70f), x(0.48f), y(0.80f), x(0.45f), y(0.86f))
            cubicTo(x(0.36f), y(0.88f), x(0.32f), y(0.74f), x(0.40f), y(0.62f))
            close()
        }
        drawPath(flipper, pinkDark)
        drawPath(flipper, ink, style = outline)

        // Mata, senyum, dan rona pipi.
        drawCircle(ink, radius = w * 0.035f, center = Offset(x(0.24f), y(0.46f)))
        drawCircle(Color.White, radius = w * 0.012f, center = Offset(x(0.252f), y(0.448f)))
        drawArc(
            color = ink,
            startAngle = 15f,
            sweepAngle = 95f,
            useCenter = false,
            topLeft = Offset(x(0.13f), y(0.48f)),
            size = Size(x(0.18f), y(0.18f)),
            style = Stroke(width = w * 0.03f, cap = StrokeCap.Round)
        )
        drawCircle(Color(0xFFFF6FA5).copy(alpha = 0.65f), radius = w * 0.055f, center = Offset(x(0.16f), y(0.58f)))
    }
}
