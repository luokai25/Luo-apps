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
                opacity = 0.35f,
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
            LuoPaintProjectLayer("Ink", true, emptyList(), 0.82f)
        )
    )

    @Test
    fun roundTripsLayerOrderVisibilityOpacityAndStrokeProperties() {
        assertEquals(sample(), LuoPaintProjectStore.decode(LuoPaintProjectStore.encode(sample())))
    }


    @Test
    fun roundTripsWorkspaceSettings() {
        val configured = sample().copy(
            activeLayer = 1,
            brushSize = 27.5f,
            opacity = 0.42f,
            selectedColorArgb = 0x8044AAEE.toInt(),
            brushPreset = "Airbrush",
            eraser = true,
            strokeStabilizer = 0.72f
        )
        assertEquals(configured, LuoPaintProjectStore.decode(LuoPaintProjectStore.encode(configured)))
    }

    @Test
    fun roundTripsEmbeddedRasterArtwork() {
        val encoded = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII="
        val project = sample().copy(baseImagePngBase64 = encoded, sourceImagePngBase64 = encoded)
        assertEquals(project, LuoPaintProjectStore.decode(LuoPaintProjectStore.encode(project)))
    }

    @Test
    fun rejectsMalformedEmbeddedRasterArtwork() {
        val invalid = sample().copy(baseImagePngBase64 = "not base64!")
        assertThrows(IOException::class.java) { LuoPaintProjectStore.encode(invalid) }
    }

    @Test
    fun readsVersionTwoProjectsWithoutRasterFields() {
        val versionTwo = String(LuoPaintProjectStore.encode(sample()), Charsets.UTF_8).replace("\"version\":5", "\"version\":2")
        assertEquals(sample(), LuoPaintProjectStore.decode(versionTwo.toByteArray(Charsets.UTF_8)))
    }


    @Test
    fun readsVersionThreeProjectsWithDefaultLayerOpacity() {
        val legacy = sample().copy(layers = sample().layers.map { it.copy(opacity = 1f) })
        val versionThree = String(LuoPaintProjectStore.encode(legacy), Charsets.UTF_8)
            .replace("\"version\":5", "\"version\":3")
            .replace(",\"opacity\":1.0,\"strokes\"", ",\"strokes\"")
        assertEquals(legacy, LuoPaintProjectStore.decode(versionThree.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun rejectsInvalidLayerOpacity() {
        val invalid = sample().copy(layers = sample().layers.mapIndexed { index, layer ->
            if (index == 0) layer.copy(opacity = 1.5f) else layer
        })
        assertThrows(IOException::class.java) { LuoPaintProjectStore.encode(invalid) }
    }


    @Test
    fun readsVersionFourProjectsWithoutStrokeStabilizer() {
        val legacy = sample().copy(strokeStabilizer = 0.35f)
        val versionFour = String(LuoPaintProjectStore.encode(legacy), Charsets.UTF_8)
            .replace("\"version\":5", "\"version\":4")
            .replace(",\"strokeStabilizer\":${legacy.strokeStabilizer.toDouble()}", "")
        assertEquals(legacy, LuoPaintProjectStore.decode(versionFour.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun rejectsInvalidStrokeStabilizer() {
        val invalid = sample().copy(strokeStabilizer = Float.NaN)
        assertThrows(IOException::class.java) { LuoPaintProjectStore.encode(invalid) }
    }

    @Test
    fun rejectsInvalidActiveLayerInWorkspaceSettings() {
        val invalid = sample().copy(activeLayer = 9)
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.encode(invalid)
        }
    }

    @Test
    fun rejectsInvalidOpacityInWorkspaceSettings() {
        val invalid = sample().copy(opacity = Float.NaN)
        assertThrows(IOException::class.java) {
            LuoPaintProjectStore.encode(invalid)
        }
    }

    @Test
    fun rejectsUnknownVersion() {
        val original = String(LuoPaintProjectStore.encode(sample()), Charsets.UTF_8)
        val changed = original.replace("\"version\":5", "\"version\":99")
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
        val changed = original.replace("[[12,24]", "[[\"12\",24]")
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
