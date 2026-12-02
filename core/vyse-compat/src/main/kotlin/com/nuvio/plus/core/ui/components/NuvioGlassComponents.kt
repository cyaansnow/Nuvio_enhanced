package com.nuvio.plus.core.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.nuvio.plus.core.ui.theme.LocalNuvioAmoledBlack
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors

val LocalNuvioBottomChromePadding = compositionLocalOf { 112.dp }

val LocalFloatingGlassBackdrop = compositionLocalOf<Any?> { null }

@Composable
fun Modifier.nuvioGlassSurface(
    shape: Shape = RoundedCornerShape(NuvioPlusTokens.Radius.card),
    backdrop: Any? = LocalFloatingGlassBackdrop.current,
    elevation: Dp = 0.dp,
    blurRadius: Dp = 0.dp,
    enableLiveBackdrop: Boolean = false,
): Modifier {
    val colors = MaterialTheme.nuvioColors
    return this
        .clip(shape)
        .background(colors.surface, shape)
        .border(
            border = BorderStroke(NuvioPlusTokens.Border.hairline, colors.hairlineBorder),
            shape = shape,
        )
}

@Composable
fun NuvioGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    backdrop: Any? = LocalFloatingGlassBackdrop.current,
    elevation: Dp = 0.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    Column(
        modifier = modifier
            .nuvioGlassSurface(
                shape = shape,
                backdrop = backdrop,
                elevation = elevation,
            )
            .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base }
            .padding(contentPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
            content()
        }
    }
}

@Composable
fun NuvioGlassPill(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    accentColor: Color = MaterialTheme.nuvioColors.accent,
    shape: Shape = RoundedCornerShape(8.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    backdrop: Any? = LocalFloatingGlassBackdrop.current,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    val bgColor = if (selected) Color.White.copy(alpha = 0.15f) else Color.Transparent
    val borderColor = if (selected) accentColor.copy(alpha = 0.75f) else colors.hairlineHighlight
    val contentColor = if (selected) colors.textPrimary else colors.textMuted

    Row(
        modifier = modifier
            .clip(shape)
            .background(bgColor, shape)
            .border(
                border = BorderStroke(NuvioPlusTokens.Border.hairline, borderColor),
                shape = shape,
            )
            .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base }
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

@Composable
fun nuvioSheetContainerColor(): Color {
    val colors = MaterialTheme.nuvioColors
    return if (LocalNuvioAmoledBlack.current) colors.background else colors.surface
}

@Composable
fun Modifier.nuvioSheetChrome(
    shape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
): Modifier {
    val colors = MaterialTheme.nuvioColors
    return this
        .clip(shape)
        .background(nuvioSheetContainerColor(), shape)
        .border(
            border = BorderStroke(NuvioPlusTokens.Border.hairline, colors.hairlineBorder),
            shape = shape,
        )
}

@Composable
fun NuvioFloatingBubbleDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    outerPadding: PaddingValues = PaddingValues(20.dp),
    minWidth: Dp = 240.dp,
    maxWidth: Dp = 420.dp,
    maxHeight: Dp = 460.dp,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    val shape = RoundedCornerShape(28.dp)
    val transitionState = remember {
        MutableTransitionState(false).apply { targetState = true }
    }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.56f)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismissRequest,
                )
                .padding(outerPadding),
            contentAlignment = alignment,
        ) {
            AnimatedVisibility(
                visibleState = transitionState,
                enter = fadeIn(tween(150)) + scaleIn(
                    initialScale = 0.96f,
                    animationSpec = tween(150),
                ),
            ) {
                Column(
                    modifier = modifier
                        .widthIn(min = minWidth, max = maxWidth)
                        .heightIn(max = maxHeight)
                        .clip(shape)
                        .background(colors.surface, shape)
                        .border(BorderStroke(1.dp, colors.hairlineHighlight), shape)
                        .clickable(
                            interactionSource = cardInteraction,
                            indication = null,
                            onClick = {},
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(contentPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
fun NuvioBubbleActionRow(
    label: String,
    icon: ImageVector? = null,
    subtitle: String? = null,
    selected: Boolean = false,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    val shape = RoundedCornerShape(12.dp)
    val tint = when {
        isDestructive -> colors.error
        selected -> colors.accent
        else -> colors.textPrimary
    }
    val bg = when {
        selected -> colors.accent.copy(alpha = 0.08f)
        isDestructive -> colors.error.copy(alpha = 0.08f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = colors.accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
