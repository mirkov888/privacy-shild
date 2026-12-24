package com.mora.shield

import android.content.Context
import android.os.Build
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD9A6),
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF00522F),
    onPrimaryContainer = Color(0xFF9BF6C1),
    secondary = Color(0xFFB3CCBB),
    onSecondary = Color(0xFF1E3428),
    secondaryContainer = Color(0xFF344C3D),
    onSecondaryContainer = Color(0xFFCFE9D9),
    tertiary = Color(0xFFA3CDDC),
    onTertiary = Color(0xFF0B3542),
    tertiaryContainer = Color(0xFF244C5A),
    onTertiaryContainer = Color(0xFFBFE9F8),
    background = Color(0xFF0B100E),
    onBackground = Color(0xFFE1EAE3),
    surface = Color(0xFF111915),
    onSurface = Color(0xFFE1EAE3),
    surfaceVariant = Color(0xFF202B25),
    onSurfaceVariant = Color(0xFFB9C9BE),
    surfaceTint = Color(0xFF7FD9A6),
    surfaceContainerLowest = Color(0xFF090E0B),
    surfaceContainerLow = Color(0xFF131B16),
    surfaceContainer = Color(0xFF17211B),
    surfaceContainerHigh = Color(0xFF212C25),
    surfaceContainerHighest = Color(0xFF2B382F),
    outline = Color(0xFF46534B),
    outlineVariant = Color(0xFF303C34),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF006D3F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9BF6C1),
    onPrimaryContainer = Color(0xFF002111),
    secondary = Color(0xFF4D6355),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE9D9),
    onSecondaryContainer = Color(0xFF092015),
    tertiary = Color(0xFF3A6573),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBFE9F8),
    onTertiaryContainer = Color(0xFF001F29),
    background = Color(0xFFF4F8F4),
    onBackground = Color(0xFF171D19),
    surface = Color(0xFFFAFCF9),
    onSurface = Color(0xFF171D19),
    surfaceVariant = Color(0xFFE7EFE8),
    onSurfaceVariant = Color(0xFF404943),
    surfaceTint = Color(0xFF006D3F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5F0),
    surfaceContainer = Color(0xFFEAEFEA),
    surfaceContainerHigh = Color(0xFFE4EAE4),
    surfaceContainerHighest = Color(0xFFDEE4DE),
    outline = Color(0xFF737F75),
    outlineVariant = Color(0xFFD0DAD1),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

/** Tema Flipper: bodi oranye, LCD oranye muda, teks hitam, pilihan hitam-oranye. */
private val FlipperColors = lightColorScheme(
    primary = Color(0xFF111111),
    onPrimary = Color(0xFFFF9E1B),
    primaryContainer = Color(0xFF111111),
    onPrimaryContainer = Color(0xFFFF9E1B),
    secondary = Color(0xFF111111),
    onSecondary = Color(0xFFFFB84D),
    secondaryContainer = Color(0xFFFFC978),
    onSecondaryContainer = Color(0xFF111111),
    tertiary = Color(0xFF111111),
    onTertiary = Color(0xFFFFB84D),
    tertiaryContainer = Color(0xFFFF9E1B),
    onTertiaryContainer = Color(0xFF111111),
    background = Color(0xFFFFB84D),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFFFB84D),
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFFFC978),
    onSurfaceVariant = Color(0xFF3A2400),
    surfaceTint = Color(0xFF111111),
    surfaceContainerLowest = Color(0xFFFFD08A),
    surfaceContainerLow = Color(0xFFFFC978),
    surfaceContainer = Color(0xFFFFC978),
    surfaceContainerHigh = Color(0xFFFFBE66),
    surfaceContainerHighest = Color(0xFFFFB84D),
    outline = Color(0xFF111111),
    outlineVariant = Color(0xFF8A5200),
    error = Color(0xFF7A1000),
    onError = Color(0xFFFFD9C2),
    errorContainer = Color(0xFFFFC4A3),
    onErrorContainer = Color(0xFF4A0A00)
)

/** Skala huruf bersama agar semua layar konsisten. */
private val MoraTypography = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp)
)

/** Bentuk sudut bersama: kartu memakai `medium` (20dp) secara bawaan. */
private val MoraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private fun Typography.withFontFamily(family: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family)
)

private val FlipperTypography = MoraTypography.withFontFamily(FontFamily.Monospace)

private val FlipperShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(12.dp)
)

/**
 * Indikasi fokus global tema Flipper: SEMUA kontrol yang bisa diklik
 * (tombol, kartu, chip, baris) mendapat bingkai hitam tebal + latar
 * terang saat tersorot D-pad, bukan hanya komponen UiKit. Tanpa ini
 * sorotan di banyak layar tidak terlihat dan D-pad terasa rusak.
 */
private class FlipperIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        FlipperIndicationNode(interactionSource)

    override fun equals(other: Any?): Boolean = other is FlipperIndication
    override fun hashCode(): Int = FlipperIndication::class.hashCode()
}

private class FlipperIndicationNode(
    private val interactionSource: InteractionSource
) : Modifier.Node(), DrawModifierNode {
    private var focused by mutableStateOf(false)
    private var pressed by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    is PressInteraction.Press -> pressed = true
                    is PressInteraction.Release -> pressed = false
                    is PressInteraction.Cancel -> pressed = false
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressed) {
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.12f),
                cornerRadius = CornerRadius(10.dp.toPx())
            )
        }
        if (focused) {
            val stroke = 3.dp.toPx()
            drawRoundRect(
                color = Color(0xFFFFE3B3).copy(alpha = 0.55f),
                cornerRadius = CornerRadius(10.dp.toPx())
            )
            drawRoundRect(
                color = Color(0xFF111111),
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(stroke)
            )
        }
    }
}

@Composable
fun MoraTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    ThemePrefs.load(context)
    val dark = when (ThemePrefs.mode) {
        ThemePrefs.MODE_LIGHT -> false
        ThemePrefs.MODE_DARK -> true
        else -> isSystemInDarkTheme()
    }
    val flipper = ThemePrefs.style == ThemePrefs.STYLE_FLIPPER
    val scheme = if (flipper) {
        FlipperColors
    } else if (ThemePrefs.dynamicColor && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val base = if (dark) DarkColors else LightColors
        val accent = ACCENTS[ThemePrefs.accent.coerceIn(0, ACCENTS.lastIndex)]
        if (dark) {
            base.copy(
                primary = accent.darkPrimary,
                onPrimary = accent.darkOnPrimary,
                primaryContainer = accent.darkContainer,
                onPrimaryContainer = accent.darkOnContainer,
                surfaceTint = accent.darkPrimary
            )
        } else {
            base.copy(
                primary = accent.lightPrimary,
                onPrimary = accent.lightOnPrimary,
                primaryContainer = accent.lightContainer,
                onPrimaryContainer = accent.lightOnContainer,
                surfaceTint = accent.lightPrimary
            )
        }
    }
    val glass = !flipper && ThemePrefs.style == ThemePrefs.STYLE_GLASS
    val finalScheme = if (glass) {
        if (dark) scheme.copy(
            background = Color.Transparent,
            surface = Color(0xFF16211B).copy(alpha = 0.55f),
            surfaceVariant = Color(0xFF202B25).copy(alpha = 0.45f),
            surfaceContainer = Color(0xFF16211B).copy(alpha = 0.55f),
            surfaceContainerHigh = Color(0xFF1C2A21).copy(alpha = 0.6f)
        ) else scheme.copy(
            background = Color.Transparent,
            surface = Color.White.copy(alpha = 0.55f),
            surfaceVariant = Color.White.copy(alpha = 0.45f),
            surfaceContainer = Color.White.copy(alpha = 0.55f),
            surfaceContainerHigh = Color.White.copy(alpha = 0.65f)
        )
    } else scheme
    MaterialTheme(
        colorScheme = finalScheme,
        typography = if (flipper) FlipperTypography else MoraTypography,
        shapes = if (flipper) FlipperShapes else MoraShapes
    ) {
        if (flipper) {
            // Bodi oranye + layar LCD. Scanline Canvas layar-penuh di atas
            // konten dihapus (v3.14.3): mahal digambar ulang dan menimpa
            // sorotan fokus; LCD cukup dari warna + bingkai hitam.
            CompositionLocalProvider(LocalIndication provides FlipperIndication()) {
                Box(Modifier.fillMaxSize().background(Color(0xFFFF8A00)).padding(8.dp)) {
                    Box(
                        Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .border(2.dp, Color(0xFF111111), RoundedCornerShape(16.dp))
                            .background(Color(0xFFFFB84D))
                    ) {
                        content()
                    }
                }
            }
        } else if (glass) {
            val gradient = if (dark) Brush.verticalGradient(
                listOf(Color(0xFF0B100E), Color(0xFF14301F), Color(0xFF0B100E))
            ) else Brush.verticalGradient(
                listOf(Color(0xFFEAF6EE), Color(0xFFCDEED9), Color(0xFFFFFFFF))
            )
            Box(Modifier.fillMaxSize().background(gradient)) { content() }
        } else {
            content()
        }
    }
}

/** Preferensi tema pengguna: mode terang/gelap, warna aksen, gaya tampilan, dan warna dinamis. */
object ThemePrefs {
    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2
    const val STYLE_STANDARD = 0
    const val STYLE_GLASS = 1
    const val STYLE_FLIPPER = 2

    var mode by mutableStateOf(MODE_SYSTEM)
    var accent by mutableStateOf(0)
    var style by mutableStateOf(STYLE_STANDARD)
    var dynamicColor by mutableStateOf(false)
    /** Getar + suara clicky tombol Flipper (saklar di Pengaturan D-pad). */
    var flipperFeedback by mutableStateOf(true)
    /** Sentuh LCD Flipper aktif (dual input sentuh + D-pad). Default nyala atas permintaan user 2026-12-24. */
    var flipperTouch by mutableStateOf(FlipperNav.TOUCH_DEFAULT)
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("mora_theme", Context.MODE_PRIVATE)
        mode = p.getInt("mode", MODE_SYSTEM)
        accent = p.getInt("accent", 0)
        style = p.getInt("style", STYLE_STANDARD).coerceIn(STYLE_STANDARD, STYLE_FLIPPER)
        dynamicColor = p.getBoolean("dynamic", false)
        flipperFeedback = p.getBoolean("flipper_feedback", true)
        flipperTouch = p.getBoolean("flipper_touch", FlipperNav.TOUCH_DEFAULT)
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("mora_theme", Context.MODE_PRIVATE).edit()
            .putInt("mode", mode)
            .putInt("accent", accent)
            .putInt("style", style)
            .putBoolean("dynamic", dynamicColor)
            .putBoolean("flipper_feedback", flipperFeedback)
            .putBoolean("flipper_touch", flipperTouch)
            .apply()
    }
}

/** Satu preset warna aksen (keluarga warna primer untuk tema terang dan gelap). */
data class AccentPreset(
    val name: String,
    val swatch: Color,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkContainer: Color,
    val darkOnContainer: Color,
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightContainer: Color,
    val lightOnContainer: Color
)

val ACCENTS: List<AccentPreset> = listOf(
    AccentPreset(
        "Hijau Mora", Color(0xFF7FD9A6),
        Color(0xFF7FD9A6), Color(0xFF00391F), Color(0xFF00522F), Color(0xFF9BF6C1),
        Color(0xFF006D3F), Color(0xFFFFFFFF), Color(0xFF9BF6C1), Color(0xFF002111)
    ),
    AccentPreset(
        "Biru", Color(0xFFA8C7FA),
        Color(0xFFA8C7FA), Color(0xFF0A305F), Color(0xFF0842A0), Color(0xFFD3E3FD),
        Color(0xFF0B57D0), Color(0xFFFFFFFF), Color(0xFFD3E3FD), Color(0xFF041E49)
    ),
    AccentPreset(
        "Ungu", Color(0xFFD0BCFF),
        Color(0xFFD0BCFF), Color(0xFF381E72), Color(0xFF4F378B), Color(0xFFEADDFF),
        Color(0xFF6750A4), Color(0xFFFFFFFF), Color(0xFFEADDFF), Color(0xFF21005D)
    ),
    AccentPreset(
        "Oranye", Color(0xFFFFBA6B),
        Color(0xFFFFBA6B), Color(0xFF4A2800), Color(0xFF6B3E00), Color(0xFFFFDCBE),
        Color(0xFF8F4C00), Color(0xFFFFFFFF), Color(0xFFFFDCBE), Color(0xFF2F1500)
    ),
    AccentPreset(
        "Merah muda", Color(0xFFFFB1C8),
        Color(0xFFFFB1C8), Color(0xFF5E1130), Color(0xFF7D2949), Color(0xFFFFD9E2),
        Color(0xFF9C3D54), Color(0xFFFFFFFF), Color(0xFFFFD9E2), Color(0xFF3E001D)
    ),
    AccentPreset(
        "Teal", Color(0xFF7ADDDD),
        Color(0xFF7ADDDD), Color(0xFF003737), Color(0xFF004F4F), Color(0xFF9EF1F1),
        Color(0xFF00696B), Color(0xFFFFFFFF), Color(0xFF9EF1F1), Color(0xFF002020)
    ),
    AccentPreset(
        "Merah", Color(0xFFFFB4AB),
        Color(0xFFFFB4AB), Color(0xFF690005), Color(0xFF93000A), Color(0xFFFFDAD6),
        Color(0xFFBA1A1A), Color(0xFFFFFFFF), Color(0xFFFFDAD6), Color(0xFF410002)
    )
)
