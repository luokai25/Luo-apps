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

private val LuoObsidian = Color(0xFF050608)
private val LuoSilver = Color(0xFFE7E9ED)

/** Shared low-cost liquid-glass atmosphere: monochrome fluid light, never a flat blue gradient. */
@Composable
fun LuoGlassBackdrop(content: @Composable BoxScope.() -> Unit) {
    val motion = rememberInfiniteTransition(label = "luoLiquidMotion")
    val drift by motion.animateFloat(-1f, 1f, infiniteRepeatable(tween(12_000), RepeatMode.Reverse), label = "liquidDrift")
    val swell by motion.animateFloat(0.92f, 1.08f, infiniteRepeatable(tween(8_000), RepeatMode.Reverse), label = "liquidSwell")
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF17191D), LuoObsidian, Color(0xFF0B0C0F), LuoObsidian)))) {
        Box(
            Modifier.align(Alignment.TopStart).offset(x = (-105).dp, y = (-95).dp).size(310.dp)
                .graphicsLayer { translationX = drift * 24f; scaleX = swell; scaleY = swell }
                .blur(78.dp).background(Brush.radialGradient(listOf(Color(0x557E838D), Color(0x22777D87), Color.Transparent)), CircleShape)
        )
        Box(
            Modifier.align(Alignment.BottomEnd).offset(x = 115.dp, y = 105.dp).size(360.dp)
                .graphicsLayer { translationX = drift * -30f; translationY = drift * 18f; scaleX = 1.1f - (swell - 1f); scaleY = swell }
                .blur(92.dp).background(Brush.radialGradient(listOf(Color(0x55777D87), Color(0x227D828C), Color.Transparent)), CircleShape)
        )
        Box(
            Modifier.align(Alignment.CenterEnd).offset(x = 145.dp, y = (-15).dp).size(220.dp)
                .graphicsLayer { translationY = drift * 34f; scaleX = swell; scaleY = 0.92f + (swell - 0.92f) * 0.7f }
                .blur(72.dp).background(Brush.radialGradient(listOf(Color(0x334F535B), Color.Transparent)), CircleShape)
        )
        // Slow, reflective liquid-chrome ribbons: the signature motion language of Luo Apps.
        LuoLiquidRibbons(drift = drift)
        // A faint moving specular wash gives the black surface depth without costly real-time blur.
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0x12FFFFFF), Color.Transparent, Color(0x08000000), Color(0x0DFFFFFF)))))
        content()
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
