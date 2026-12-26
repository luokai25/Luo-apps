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
import androidx.compose.runtime.SideEffect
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

/** Maps shared monochrome surface and text tokens for Light mode while preserving semantic accent colors. */
internal fun LuoThemeColor(color: Color): Color {
    if (!LuoThemePrefs.isLight) return color
    return when (color) {
        Color(0xFF08090C), Color(0xFF090B10), Color(0xFF0C0F14), Color(0xFF0D1118),
        Color(0xFF0D131D), Color(0xFF101722), Color(0xFF111722), Color(0xFF17191D),
        Color(0xFF171B22), Color(0xFF171D27), Color(0xFF1A1F27), Color(0xFF202630),
        Color(0xFF202833), Color(0xFF202A38), Color(0xFF151D28), Color(0xFF081018),
        Color(0xFF0C121B), Color(0xFF10151D), Color(0xFF10151E), Color(0xFF080B12),
        Color(0xFF111925), Color(0xFF182434), Color(0xFF1A2634), Color(0xFF203044),
        Color(0xFF111D2A), Color(0xFF151A21), Color(0xFF0B1018), Color(0xFF07090D),
        Color(0xFF080A0F), Color(0xFF0A0D13), Color(0xFF090B0F), Color(0xFF05070A),
        Color(0xFF080B10), Color(0xFF0C1017), Color(0xFF07111E), Color(0xFF111923),
        Color(0xFF172333), Color(0xFF14251F), Color(0xFF291A1D), Color(0xFF11151B),
        Color(0xFF090B10) -> Color(0xFFF4F5F7)
        Color(0xFF253348), Color(0xFF20384E), Color(0xFF29476A), Color(0xFF24364B),
        Color(0xFF1B2634), Color(0xFF26364A), Color(0xFF26364B), Color(0xFF28384D),
        Color(0xFF29435C), Color(0xFF263D57), Color(0xFF315E8F), Color(0xFF315F91),
        Color(0xFF244B73), Color(0xFF20364A), Color(0xFF182333), Color(0xFF3A485B),
        Color(0xFF40536B), Color(0xFF46566A), Color(0xFF526174), Color(0xFF53667C),
        Color(0xFF586579), Color(0xFF596779), Color(0xFF64758A), Color(0xFF667384),
        Color(0xFF34363B), Color(0xFF343B46), Color(0xFF3A3D43), Color(0xFF414A56),
        Color(0xFF55585F), Color(0xFF555B64) -> Color(0xFFE8EBEF)
        Color(0xFFF2F6FC), Color(0xFFE9EDF4), Color(0xFFE8EDF4), Color(0xFFE8EDF5),
        Color(0xFFE9EDF2), Color(0xFFE2E4E8), Color(0xFFF0F4FA), Color(0xFFF4F8FF),
        Color(0xFFDCEBFA), Color(0xFFE5EFFB), Color(0xFFDCEEFF), Color(0xFFE6EDF7),
        Color(0xFFEAF0F8), Color(0xFFD6E3F2), Color(0xFFD9E4F0), Color(0xFFE4EAF1),
        Color(0xFFE1ECF8), Color(0xFFD5DEE8) -> Color(0xFF171A20)
        Color(0xFFA8B6C8), Color(0xFF9BA8B8), Color(0xFFB8C4D2), Color(0xFFB8C5D5),
        Color(0xFF9AA6B6), Color(0xFF9CAABD), Color(0xFF9EACBD), Color(0xFF9BAFC6),
        Color(0xFF91A0B4), Color(0xFFB9C5D2), Color(0xFFBFC2C8), Color(0xFFB9BDC5),
        Color(0xFFC4C7CD), Color(0xFFC6C9CF), Color(0xFFCFD2D8), Color(0xFFD2D8E2),
        Color(0xFFCFD9E7), Color(0xFFD6D8DD) -> Color(0xFF626B77)
        Color(0x33FFFFFF) -> Color(0x33000000)
        Color(0x22FFFFFF) -> Color(0x22000000)
        Color(0x35FFFFFF) -> Color(0x35000000)
        Color(0x55FFFFFF) -> Color(0x55000000)
        Color(0x66FFFFFF) -> Color(0x66000000)
        Color(0x77FFFFFF) -> Color(0x77000000)
        Color(0x44FFFFFF) -> Color(0x44000000)
        Color(0x1FFFFFFF) -> Color(0x1F000000)
        Color(0x2BFFFFFF) -> Color(0x2B000000)
        Color(0x24FFFFFF) -> Color(0x24000000)
        Color(0x1EFFFFFF) -> Color(0x1E000000)
        Color(0x1BFFFFFF) -> Color(0x1B000000)
        Color(0x2EFFFFFF) -> Color(0x2E000000)
        Color(0x18FFFFFF) -> Color(0x18000000)
        Color(0x14FFFFFF) -> Color(0x14000000)
        Color(0xB8222429), Color(0xB81A1B1F) -> Color(0xB8E5E8EC)
        else -> color
    }
}

internal object LuoPalette {
    val background get() = if (LuoThemePrefs.isLight) Color(0xFFFFFFFF) else Color(0xFF000000)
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
fun LuoGlassBackdrop(showCenterMark: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    LuoThemePrefs.refresh(context)
    val lightAppearance = LuoThemePrefs.isLight
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window
        if (window != null) {
            window.statusBarColor = if (lightAppearance) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            window.navigationBarColor = if (lightAppearance) android.graphics.Color.rgb(244, 245, 247) else android.graphics.Color.BLACK
            @Suppress("DEPRECATION")
            view.systemUiVisibility = if (lightAppearance) {
                android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                    (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            } else {
                0
            }
        }
    }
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
            if (showCenterMark) {
                AsyncImage(
                    model = R.drawable.luo_center_mark,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.align(Alignment.Center)
                        .fillMaxWidth(0.88f)
                        .aspectRatio(1f)
                        .graphicsLayer { alpha = 1f }
                )
            }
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
