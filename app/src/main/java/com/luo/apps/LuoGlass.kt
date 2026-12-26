package com.luo.apps

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object LuoThemePrefs {
    private const val FILE = "luo_appearance"
    private const val KEY_LIGHT = "light_theme"
    var isLight by androidx.compose.runtime.mutableStateOf(false)
        private set

    fun isLight(context: android.content.Context): Boolean =
        context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE).getBoolean(KEY_LIGHT, false)

    fun refresh(context: android.content.Context) { isLight = isLight(context) }

    fun setLight(context: android.content.Context, light: Boolean) {
        context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY_LIGHT, light).apply()
        isLight = light
    }
}

internal object LuoPalette {
    val background get() = if (LuoThemePrefs.isLight) Color(0xFFF4F5F7) else Color(0xFF08090C)
    val upper get() = if (LuoThemePrefs.isLight) Color(0xFFE8EBEF) else Color(0xFF11141A)
    val surface get() = if (LuoThemePrefs.isLight) Color(0xFFFFFFFF) else Color(0xFF15191F)
    val surfaceRaised get() = if (LuoThemePrefs.isLight) Color(0xFFDDE1E6) else Color(0xFF1B2028)
    val iconFace get() = Color(0xFF030406)
    val text get() = if (LuoThemePrefs.isLight) Color(0xFF171A20) else Color(0xFFF0F1F4)
    val silverHighlight get() = if (LuoThemePrefs.isLight) Color(0xFF505965) else Color(0xFFAEB4BD)
    val silverBorder get() = if (LuoThemePrefs.isLight) Color(0xFF9AA2AC) else Color(0xFF858C96)
    val muted get() = if (LuoThemePrefs.isLight) Color(0xFF626B77) else Color(0xFF9299A4)
    val amber = Color(0xFFFFB52E)
}

private val LuoFontFamily = FontFamily(Font(R.font.manrope, FontWeight.Normal))
private val LuoTypography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = LuoFontFamily),
        displayMedium = base.displayMedium.copy(fontFamily = LuoFontFamily),
        displaySmall = base.displaySmall.copy(fontFamily = LuoFontFamily),
        headlineLarge = base.headlineLarge.copy(fontFamily = LuoFontFamily),
        headlineMedium = base.headlineMedium.copy(fontFamily = LuoFontFamily),
        headlineSmall = base.headlineSmall.copy(fontFamily = LuoFontFamily),
        titleLarge = base.titleLarge.copy(fontFamily = LuoFontFamily),
        titleMedium = base.titleMedium.copy(fontFamily = LuoFontFamily),
        titleSmall = base.titleSmall.copy(fontFamily = LuoFontFamily),
        bodyLarge = base.bodyLarge.copy(fontFamily = LuoFontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = LuoFontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = LuoFontFamily),
        labelLarge = base.labelLarge.copy(fontFamily = LuoFontFamily),
        labelMedium = base.labelMedium.copy(fontFamily = LuoFontFamily),
        labelSmall = base.labelSmall.copy(fontFamily = LuoFontFamily)
    )
}



/** Shared Luo identity backdrop used by the launcher and every app surface. */
@Composable
fun LuoGlassBackdrop(content: @Composable BoxScope.() -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    LuoThemePrefs.refresh(context)
    val scheme = if (LuoThemePrefs.isLight) androidx.compose.material3.lightColorScheme(
        background = LuoPalette.background, surface = LuoPalette.surface, primary = LuoPalette.silverHighlight,
        onBackground = LuoPalette.text, onSurface = LuoPalette.text
    ) else androidx.compose.material3.darkColorScheme(
        background = LuoPalette.background, surface = LuoPalette.surface, primary = LuoPalette.silverHighlight,
        onBackground = LuoPalette.text, onSurface = LuoPalette.text
    )
    MaterialTheme(colorScheme = scheme, typography = LuoTypography) {
        // Render the supplied high-resolution chrome mark as a separate transparent layer.
        Box(Modifier.fillMaxSize().background(LuoPalette.background)) {
            AsyncImage(
                model = R.drawable.luo_center_mark,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.Center)
                    .fillMaxWidth(0.88f)
                    .aspectRatio(1f)
                    .graphicsLayer { alpha = 0.18f }
            )
            content()
        }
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
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(listOf(Color(0x77AEB4BD), Color(0x26858C96), Color(0x55858C96), Color(0x66858C96)))
        )
    ) {
        Box(
            Modifier.fillMaxWidth().clip(shape).background(
                Brush.linearGradient(
                    if (LuoThemePrefs.isLight) {
                        if (subtle) listOf(Color(0xF7FFFFFF), Color(0xF1F0F2F5), Color(0xF7FFFFFF))
                        else listOf(Color(0xFFFFFFFF), Color(0xFFF0F2F5), Color(0xFFFFFFFF))
                    } else {
                        if (subtle) listOf(Color(0xE611141A), Color(0xE808090C), Color(0xE6171C23))
                        else listOf(Color(0xF0181D25), Color(0xF008090C), Color(0xF01B2028))
                    }
                )
            )
        ) {
            Box(
                Modifier.fillMaxWidth().height(1.dp).align(Alignment.TopCenter)
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x66AEB4BD), Color.Transparent)))
            )
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(listOf(Color(0x12FFFFFF), Color.Transparent, Color(0x10000000)))
                )
            )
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
            color = LuoPalette.surface,
            border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0x77AEB4BD), Color(0x22858C96), Color(0x55858C96)))),
            tonalElevation = 0.dp,
            shadowElevation = 9.dp
        ) { Box(contentAlignment = Alignment.Center) { icon() } }
    }
}
