package com.luo.apps

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Shared PDF page image with bounded pinch zoom and panning.
 * Zoom and pan reset whenever a different page bitmap is displayed.
 */
@Composable
internal fun LuoPdfPageImage(
    bitmap: Bitmap,
    pageKey: Int,
    contentDescription: String,
    maxHeight: Dp
) {
    var zoom by remember(pageKey, bitmap) { mutableStateOf(1f) }
    var pan by remember(pageKey, bitmap) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextZoom = (zoom * zoomChange).coerceIn(1f, 4f)
        zoom = nextZoom
        val maxX = viewport.width * (nextZoom - 1f) / 2f
        val maxY = viewport.height * (nextZoom - 1f) / 2f
        pan = if (nextZoom <= 1f) Offset.Zero else Offset(
            x = (pan.x + panChange.x).coerceIn(-maxX, maxX),
            y = (pan.y + panChange.y).coerceIn(-maxY, maxY)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .clip(RoundedCornerShape(12.dp))
            .onSizeChanged { viewport = it }
            .transformable(state = transformState)
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                },
            contentScale = ContentScale.Fit
        )
    }
}
