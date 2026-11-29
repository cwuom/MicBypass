package dev.micbypass.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import dev.micbypass.R

/**
 * 录音棚调音台：铝灰面板 + 嵌入式深色仪表窗，琥珀色是“信号在走”，红色只表示“被切断”。
 * 仪表窗在明暗两种主题下都是深色，所以有一组独立的 display* 颜色。
 */
@Immutable
data class Palette(
    val panel: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val signal: Color,
    val onSignal: Color,
    val cut: Color,
    val display: Color,
    val displayInk: Color,
    val displayMuted: Color,
    val displayLine: Color,
) {
    // 仪表窗内的信号色固定用暗底版本，保证对比度
    val displaySignal: Color get() = DISPLAY_SIGNAL
    val displayCut: Color get() = DISPLAY_CUT
}

private val DISPLAY_SIGNAL = Color(0xFFFFB71B)
private val DISPLAY_CUT = Color(0xFFFF6B5E)

private val LightPalette = Palette(
    panel = Color(0xFFE8EBEE),
    surface = Color(0xFFF2F4F6),
    raised = Color(0xFFFFFFFF),
    ink = Color(0xFF171A1E),
    muted = Color(0xFF59616B),
    line = Color(0xFFD0D5DB),
    signal = Color(0xFFF2A900),
    onSignal = Color(0xFF1B1400),
    cut = Color(0xFFC8372D),
    display = Color(0xFF16191D),
    displayInk = Color(0xFFECEFF2),
    displayMuted = Color(0xFF8E97A1),
    displayLine = Color(0xFF2E343B),
)

private val DarkPalette = Palette(
    panel = Color(0xFF111316),
    surface = Color(0xFF181B1F),
    raised = Color(0xFF1F2328),
    ink = Color(0xFFE7E9EC),
    muted = Color(0xFF9AA3AD),
    line = Color(0xFF30363D),
    signal = Color(0xFFFFB71B),
    onSignal = Color(0xFF241A00),
    cut = Color(0xFFFF6B5E),
    display = Color(0xFF0A0C0E),
    displayInk = Color(0xFFE7E9EC),
    displayMuted = Color(0xFF8D96A0),
    displayLine = Color(0xFF252A30),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** 全局动效参数：状态切换用略带回弹的弹簧，进出场用减速曲线。 */
object Motion {
    val EaseOut = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val SHORT = 180
    const val MEDIUM = 320
    const val LONG = 480
    const val STAGGER = 45

    fun <T> bouncy() = spring<T>(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
    fun <T> settle() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    val offsetSpring = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))
}

val Barlow = FontFamily(
    Font(R.font.barlow_sc_medium, FontWeight.Medium),
    Font(R.font.barlow_sc_semibold, FontWeight.SemiBold),
)

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.barlow(size: Float, weight: FontWeight = FontWeight.SemiBold, line: Float = size * 1.2f, tracking: Float = 0f) =
        copy(fontFamily = Barlow, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)
    return base.copy(
        displaySmall = base.displaySmall.barlow(40f, line = 44f),
        headlineMedium = base.headlineMedium.barlow(30f, line = 34f),
        headlineSmall = base.headlineSmall.barlow(24f, line = 28f),
        titleLarge = base.titleLarge.barlow(22f),
        titleMedium = base.titleMedium.barlow(18f),
        titleSmall = base.titleSmall.barlow(15f, FontWeight.Medium),
        labelLarge = base.labelLarge.barlow(15f),
        labelMedium = base.labelMedium.barlow(13f, FontWeight.Medium, tracking = 0.4f),
        labelSmall = base.labelSmall.barlow(12f, FontWeight.SemiBold, tracking = 1.2f),
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = base.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
    )
}

@Composable
fun MicBypassTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) DarkPalette else LightPalette
    // primary 驱动文字按钮、单选框和光标，用墨色保证对比度；琥珀只用于填充
    val scheme = remember(dark) {
        if (dark) {
            darkColorScheme(
                primary = p.ink, onPrimary = p.panel, primaryContainer = p.signal, onPrimaryContainer = p.onSignal,
                secondaryContainer = p.signal, onSecondaryContainer = p.onSignal,
                background = p.panel, onBackground = p.ink, surface = p.panel, onSurface = p.ink,
                surfaceVariant = p.surface, onSurfaceVariant = p.muted, surfaceContainer = p.raised,
                surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised, surfaceContainerLow = p.surface,
                inverseSurface = p.ink, inverseOnSurface = p.panel,
                outline = p.line, outlineVariant = p.line, error = p.cut,
            )
        } else {
            lightColorScheme(
                primary = p.ink, onPrimary = p.panel, primaryContainer = p.signal, onPrimaryContainer = p.onSignal,
                secondaryContainer = p.signal, onSecondaryContainer = p.onSignal,
                background = p.panel, onBackground = p.ink, surface = p.panel, onSurface = p.ink,
                surfaceVariant = p.surface, onSurfaceVariant = p.muted, surfaceContainer = p.raised,
                surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised, surfaceContainerLow = p.surface,
                inverseSurface = p.ink, inverseOnSurface = p.panel,
                outline = p.line, outlineVariant = p.line, error = p.cut,
            )
        }
    }
    val type = remember { typography() }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}
