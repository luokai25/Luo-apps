package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.IOException

class LuoPaintProjectStoreTest {
    private fun sample() = LuoPaintProject(
        canvasWidth = 1200,
        canvasHeight = 1800,
        layers = listOf(
            LuoPaintProjectLayer(
                title = "Background",
                visible = false,
                strokes = listOf(
                    LuoPaintProjectStroke(
                        colorArgb = 0xFF123456.toInt(),
                        width = 7.5f,
                        isEraser = false,
                        brushPreset = "Pencil",
                        points = listOf(LuoPaintProjectPoint(12f, 24f), LuoPaintProjectPoint(80.5f, 99f))
                    )
                )
            ),
            LuoPaintProjectLayer("Ink", true, emptyList())
        )
    )

    @Test
    fun roundTripsLayerOrderVisibilityAndStrokeProperties() {
        assertEquals(sample(), LuoPaintProjectStore.decode(LuoPaintProjectStore.encode(sample())))
    }

    @Test
    fun rejectsUnknownVersion() {
        val original = String(LuoPaintProjectStore.encode(sample()), Charsets.UTF_8)
        val changed = original.replace("\"version\":1", "\"version\":99")
        assertNotEquals(original, changed)
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.decode(changed.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun rejectsNonFiniteCoordinates() {
        val layer = sample().layers.first()
        val invalid = sample().copy(layers = listOf(layer.copy(
            strokes = listOf(layer.strokes.first().copy(points = listOf(LuoPaintProjectPoint(Float.NaN, 10f))))
        )))
        assertThrows(IOException::class.java) { LuoPaintProjectStore.encode(invalid) }
    }


    @Test
    fun rejectsMissingRequiredLayerVisibility() {
        val original = String(LuoPaintProjectStore.encode(sample()), Charsets.UTF_8)
        val changed = original.replace(",\"visible\":false", "")
        assertNotEquals(original, changed)
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.decode(changed.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun rejectsStringPointCoordinates() {
        val original = String(LuoPaintProjectStore.encode(sample()), Charsets.UTF_8)
        val changed = original.replace("[12.0,24.0]", "[\"12.0\",24.0]")
        assertNotEquals(original, changed)
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.decode(changed.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun rejectsOversizedInputBeforeParsing() {
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.decode(ByteArray(LuoPaintProjectStore.MAX_PROJECT_BYTES + 1))
        }
    }
}
