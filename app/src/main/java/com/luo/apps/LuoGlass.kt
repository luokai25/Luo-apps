package com.luo.apps

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val LocalLuoBackdropDrift = compositionLocalOf { 0f }

internal object LuoPalette {
    val background = Color(0xFF08090C)
    val upper = Color(0xFF11141A)
    val surface = Color(0xFF15191F)
    val surfaceRaised = Color(0xFF1B2028)
    val iconFace = Color(0xFF030406)
    val text = Color(0xFFF0F1F4)
    val silverHighlight = Color(0xFFAEB4BD)
    val silverBorder = Color(0xFF858C96)
    val muted = Color(0xFF9299A4)
    val amber = Color(0xFFFFB52E)
}


/** Shared low-cost liquid-glass atmosphere: monochrome fluid light, never a flat blue gradient. */
@Composable
fun LuoGlassBackdrop(content: @Composable BoxScope.() -> Unit) {
    val motion = rememberInfiniteTransition(label = "odinforceMotion")
    val phase by motion.animateFloat(0f, 1f,
        infiniteRepeatable(tween(7200), RepeatMode.Reverse), label = "odinforcePhase")
    Box(Modifier.fillMaxSize().background(LuoPalette.background)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(LuoPalette.upper, LuoPalette.background, Color(0xFF030406))))
            // Large, branching Odinforce discharges remain behind app content.
            repeat(9) { index ->
                val fromLeft = index % 2 == 0
                val sign = if (fromLeft) 1f else -1f
                val edge = if (fromLeft) -w * .035f else w * 1.035f
                val travel = (phase + index * .137f) % 1f
                val y = h * (.025f + index * .145f)
                val reach = w * (.46f + .22f * kotlin.math.abs(kotlin.math.sin((travel + index) * 3.1f)))
                val bolt = Path().apply {
                    moveTo(edge, y)
                    lineTo(edge + sign * reach * .16f, y + h * .045f)
                    lineTo(edge + sign * reach * .09f, y + h * .095f)
                    lineTo(edge + sign * reach * .42f, y + h * .135f)
                    lineTo(edge + sign * reach * .31f, y + h * .19f)
                    lineTo(edge + sign * reach * .72f, y + h * .235f)
                    lineTo(edge + sign * reach * .60f, y + h * .29f)
                    lineTo(edge + sign * reach, y + h * .345f)
                }
                val pulse = .56f + .34f * (0.5f + 0.5f * kotlin.math.sin(phase * 6.283f + index))
                drawPath(bolt, Color(0xFFFF7900).copy(alpha = .42f * pulse), style = Stroke(width = 48.dp.toPx()))
                drawPath(bolt, Color(0xFFFF9B1A).copy(alpha = .58f * pulse), style = Stroke(width = 19.dp.toPx()))
                drawPath(bolt, Color(0xFFFFC247).copy(alpha = .72f * pulse), style = Stroke(width = 7.dp.toPx()))
                drawPath(bolt, Color(0xFFFFE7B0).copy(alpha = .86f * pulse), style = Stroke(width = 2.3.dp.toPx()))
                repeat(5) { branchIndex ->
                    val branchY = y + h * (.075f + branchIndex * .085f)
                    val startX = edge + sign * reach * (.12f + branchIndex * .25f)
                    val branchReach = w * (.16f + .055f * ((index + branchIndex) % 3))
                    val branch = Path().apply {
                        moveTo(startX, branchY)
                        lineTo(startX + sign * branchReach * .34f, branchY + h * .018f)
                        lineTo(startX + sign * branchReach * .25f, branchY + h * .062f)
                        lineTo(startX + sign * branchReach, branchY + h * .095f)
                    }
                    drawPath(branch, Color(0xFFFF8A0A).copy(alpha = .38f * pulse), style = Stroke(width = 17.dp.toPx()))
                    drawPath(branch, Color(0xFFFFC247).copy(alpha = .65f * pulse), style = Stroke(width = 4.6.dp.toPx()))
                    drawPath(branch, Color(0xFFFFE6B0).copy(alpha = .78f * pulse), style = Stroke(width = 1.4.dp.toPx()))
                }
            }
            // Keep the center legible while the energy frames the interface.
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .22f), Color.Transparent, Color.Black.copy(alpha = .22f))))
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .10f), Color.Transparent, Color.Black.copy(alpha = .20f))))
        }
        CompositionLocalProvider(LocalLuoBackdropDrift provides (phase * 2f - 1f)) { content() }
    }
}

/** Lightweight flowing chrome highlights, drawn once over the shared backdrop. */
@Composable
private fun LuoLiquidRibbons(drift: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val shift = drift * w * 0.055f
        val first = Path().apply {
            moveTo(-w * 0.12f + shift, h * 0.31f)
            cubicTo(w * 0.18f + shift, h * 0.12f, w * 0.40f - shift, h * 0.54f, w * 0.72f + shift, h * 0.34f)
            cubicTo(w * 0.90f + shift, h * 0.23f, w * 1.02f - shift, h * 0.36f, w * 1.12f, h * 0.25f)
        }
        val second = Path().apply {
            moveTo(-w * 0.08f, h * 0.76f)
            cubicTo(w * 0.22f - shift, h * 0.57f, w * 0.52f + shift, h * 0.92f, w * 0.82f - shift, h * 0.69f)
            cubicTo(w * 0.96f - shift, h * 0.58f, w * 1.05f, h * 0.72f, w * 1.12f, h * 0.61f)
        }
        val chrome = Brush.linearGradient(
            listOf(Color.Transparent, Color(0x227E838D), Color(0x66FFFFFF), Color(0x337F858F), Color.Transparent),
            start = androidx.compose.ui.geometry.Offset(0f, h * 0.18f),
            end = androidx.compose.ui.geometry.Offset(w, h * 0.82f)
        )
        drawPath(first, chrome, style = Stroke(width = 1.15.dp.toPx()))
        drawPath(second, chrome, style = Stroke(width = 1.35.dp.toPx()))
    }
}

@Composable
fun LuoGlassPanel(
    modifier: Modifier = Modifier,
    radius: Dp = 22.dp,
    subtle: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(radius)
    Surface(
        modifier = modifier,
        shape = shape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = if (subtle) 5.dp else 12.dp,
        border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0x99FFFFFF), Color(0x24FFFFFF), Color(0x557B8089), Color(0x66FFFFFF))))
    ) {
        Box(Modifier.fillMaxWidth().clip(shape).background(
            Brush.linearGradient(if (subtle) listOf(Color(0x3AFFFFFF), Color(0x12FFFFFF), Color(0x1C777D87)) else listOf(Color(0x4AFFFFFF), Color(0x18FFFFFF), Color(0x243A3D43), Color(0x187D828C)))
        )) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x22FFFFFF), Color.Transparent, Color(0x0DFFFFFF)))))
            content()
        }
    }
}

/** Reusable spring press feedback for touch-first controls. */
@Composable
fun LuoGlassPressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(20.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "luoGlassPressScale"
    )
    Box(
        modifier = modifier.scale(scale).clip(shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
        content = content
    )
}

/** Reveal content with a short fade and lift; useful for panels and newly opened sections. */
@Composable
fun LuoGlassReveal(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + slideInVertically(initialOffsetY = { it / 14 }, animationSpec = tween(280)),
        exit = androidx.compose.animation.fadeOut(tween(140))
    ) { content() }
}

@Composable
fun LuoGlassIconButton(onClick: () -> Unit, icon: @Composable () -> Unit) {
    LuoGlassPressable(onClick = onClick, modifier = Modifier.size(42.dp), shape = CircleShape) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = CircleShape,
            color = Color(0x2AFFFFFF),
            border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0xAAFFFFFF), Color(0x337A7F88)))),
            tonalElevation = 0.dp,
            shadowElevation = 9.dp
        ) { Box(contentAlignment = Alignment.Center) { icon() } }
    }
}
