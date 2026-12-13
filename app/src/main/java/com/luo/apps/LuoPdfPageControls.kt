package com.luo.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Shared compact PDF navigation. Scrubbing only renders after the finger is released,
 * avoiding repeated bitmap allocations while the user drags across a long document.
 */
@Composable
internal fun LuoPdfPageControls(
    pageIndex: Int,
    pageCount: Int,
    loading: Boolean,
    onPageChange: (Int) -> Unit,
    contentColor: Color = Color(0xFFA3ADBA)
) {
    if (pageCount <= 0) return
    var seekPage by remember(pageIndex, pageCount, loading) { mutableStateOf((pageIndex + 1).toFloat()) }

    Column(Modifier.fillMaxWidth()) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                enabled = pageIndex > 0 && !loading,
                onClick = { onPageChange(pageIndex - 1) }
            ) { Text("Previous") }

            Text("Page ${pageIndex + 1} / $pageCount", color = contentColor, fontSize = 11.sp)

            TextButton(
                enabled = pageIndex < pageCount - 1 && !loading,
                onClick = { onPageChange(pageIndex + 1) }
            ) { Text("Next") }
        }

        if (pageCount > 1) {
            Slider(
                value = seekPage.coerceIn(1f, pageCount.toFloat()),
                onValueChange = { seekPage = it },
                onValueChangeFinished = {
                    val requested = seekPage.roundToInt().coerceIn(1, pageCount) - 1
                    if (requested != pageIndex && !loading) onPageChange(requested)
                },
                valueRange = 1f..pageCount.toFloat(),
                enabled = !loading
            )
        }
    }
}
