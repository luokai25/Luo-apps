package com.luo.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun LuoGlassBackdrop(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF293B53), Color(0xFF101925), Color(0xFF070A10))))) {
        Box(Modifier.offset(x = (-85).dp, y = 70.dp).size(230.dp).blur(75.dp).background(Color(0x557DADEB), CircleShape))
        Box(Modifier.align(Alignment.BottomEnd).offset(x = 90.dp, y = (-90).dp).size(270.dp).blur(85.dp).background(Color(0x445D8ABF), CircleShape))
        Box(Modifier.align(Alignment.CenterEnd).offset(x = 120.dp, y = 20.dp).size(160.dp).blur(65.dp).background(Color(0x3346B8C8), CircleShape))
        content()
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
    Box(
        modifier.shadowGlass().clip(shape)
            .background(Brush.linearGradient(if (subtle) listOf(Color(0x27FFFFFF), Color(0x0DFFFFFF), Color(0x1A91B8E8)) else listOf(Color(0x3BFFFFFF), Color(0x18FFFFFF), Color(0x105B86B7))))
            .border(1.dp, Brush.linearGradient(listOf(Color(0x77FFFFFF), Color(0x1FFFFFFF), Color(0x44B7D8FF))), shape)
            .then(modifier)
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x14FFFFFF), Color.Transparent, Color(0x0D7FB6E8)))))
        content()
    }
}

private fun Modifier.shadowGlass(): Modifier = this
@Composable
fun LuoGlassIconButton(onClick: () -> Unit, icon: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Color(0x26FFFFFF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x55FFFFFF)), tonalElevation = 0.dp, shadowElevation = 8.dp, modifier = Modifier.size(42.dp)) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}
