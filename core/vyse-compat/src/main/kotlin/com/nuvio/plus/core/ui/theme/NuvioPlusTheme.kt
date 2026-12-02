package com.nuvio.plus.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object NuvioPlusTokens {
    object Border {
        val hairline: Dp = 1.dp
    }

    object Radius {
        val card: Dp = 12.dp
        val hero: Dp = 24.dp
        val miniPlayer: Dp = 16.dp
        val pill: Dp = 999.dp
    }

    object Space {
        val xs: Dp = 4.dp
        val sm: Dp = 8.dp
        val md: Dp = 12.dp
        val lg: Dp = 16.dp
        val xl: Dp = 24.dp
    }
}

@Immutable
data class NuvioPlusColors(
    val background: Color = Color(0xFF0D0D0D),
    val surface: Color = Color(0xFF1A1A1A),
    val surfaceElevated: Color = Color(0xFF242424),
    val glassSurface: Color = Color(0xFF242424),
    val glassFallback: Color = Color(0xFF1A1A1A),
    val accent: Color = Color(0xFFFFFFFF),
    val onAccent: Color = Color(0xFF111111),
    val glowColor: Color = Color(0xFFD0D5DD),
    val textPrimary: Color = Color(0xFFF5F7F8),
    val textSecondary: Color = Color(0xFFB8BEC5),
    val textMuted: Color = Color(0xFF969CA3),
    val hairlineBorder: Color = Color(0xFF252A2A),
    val hairlineHighlight: Color = Color(0xFF3A4040),
    val error: Color = Color(0xFFE36A8A),
)

val LocalNuvioPlusColors = staticCompositionLocalOf { NuvioPlusColors() }

val LocalNuvioAmoledBlack = staticCompositionLocalOf { false }

val LocalNuvioLiquidGlassEnabled = staticCompositionLocalOf { true }

val MaterialTheme.nuvioColors: NuvioPlusColors
    @Composable
    @ReadOnlyComposable
    get() = LocalNuvioPlusColors.current
