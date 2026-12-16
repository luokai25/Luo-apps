package com.luo.apps

import android.media.AudioAttributes
import android.media.SoundPool
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

@RunWith(AndroidJUnit4::class)
class LuoInstrumentSampleAssetTest {
    @Test
    fun everyMappedSampleAssetExistsInTheInstalledApplication() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packs = listOf(
            "meta-piano",
            "meta-nylon-guitar",
            "meta-steel-guitar",
            "vcsl-marimba",
            "vcsl-darbuka"
        )
        var checkedSamples = 0
        packs.forEach { packId ->
            val regions = context.assets.open("luo-instruments/$packId/map.sfz")
                .bufferedReader().use { LuoSfzParser.parse(it.readText()) }
            assertTrue("No SFZ regions were parsed for $packId.", regions.isNotEmpty())
            val samplePaths = regions.map { region ->
                val relativePath = LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath)
                    ?: throw AssertionError("Unsafe or unresolved sample path in $packId: ${region.sample}")
                "luo-instruments/$packId/$relativePath"
            }.distinct()
            samplePaths.forEach { assetPath ->
                if (assetPath.endsWith(".wav.gz", ignoreCase = true)) {
                    GZIPInputStream(context.assets.open(assetPath)).use { input ->
                        val header = ByteArray(12)
                        var offset = 0
                        while (offset < header.size) {
                            val count = input.read(header, offset, header.size - offset)
                            assertTrue("Compressed WAV is truncated: $assetPath", count > 0)
                            offset += count
                        }
                        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
                        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
                    }
                } else {
                    context.assets.open(assetPath).use { input ->
                        assertTrue("Mapped sample is empty: $assetPath", input.read() >= 0)
                    }
                }
                checkedSamples++
            }
        }
        assertTrue("No factory sample assets were checked.", checkedSamples > 0)
    }

    @Test
    fun everyBundledFactoryPackResolvesAndDecodesInSoundPool() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packs = listOf(
            "meta-piano",
            "meta-nylon-guitar",
            "meta-steel-guitar",
            "vcsl-marimba",
            "vcsl-darbuka"
        )
        val pool = SoundPool.Builder()
            .setMaxStreams(packs.size)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .build()
        val latch = CountDownLatch(packs.size)
        val statuses = ConcurrentHashMap<Int, Int>()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            statuses[sampleId] = status
            latch.countDown()
        }

        try {
            val sampleIds = packs.map { packId ->
                val regions = context.assets.open("luo-instruments/$packId/map.sfz")
                    .bufferedReader().use { LuoSfzParser.parse(it.readText()) }
                val bank = LuoSfzSampleBank(regions)
                val region = bank.regionFor(60, 96)
                    ?: regions.firstOrNull()
                    ?: throw AssertionError("No SFZ regions found for $packId")
                val relativePath = LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath)
                    ?: throw AssertionError("Unsafe or unresolved sample path in $packId")
                val assetPath = "luo-instruments/$packId/$relativePath"
                if (assetPath.endsWith(".wav.gz", ignoreCase = true)) {
                    val cachedSample = context.cacheDir.resolve("luo-test-${packId}-${relativePath.replace('/', '_').removeSuffix(".gz")}")
                    GZIPInputStream(context.assets.open(assetPath)).use { input ->
                        cachedSample.outputStream().use { output -> input.copyTo(output) }
                    }
                    pool.load(cachedSample.absolutePath, 1)
                } else if (assetPath.endsWith(".wav", ignoreCase = true)) {
                    val cachedSample = context.cacheDir.resolve("luo-test-${packId}-${relativePath.replace('/', '_')}")
                    context.assets.open(assetPath).use { input ->
                        cachedSample.outputStream().use { output -> input.copyTo(output) }
                    }
                    pool.load(cachedSample.absolutePath, 1)
                } else {
                    context.assets.openFd(assetPath).use { descriptor -> pool.load(descriptor, 1) }
                }
            }

            assertTrue("A factory sample returned an invalid SoundPool ID.", sampleIds.all { it != 0 })
            assertTrue(
                "Factory samples did not finish decoding within 45 seconds.",
                latch.await(45, TimeUnit.SECONDS)
            )
            sampleIds.forEachIndexed { index, sampleId ->
                assertEquals("SoundPool failed to decode ${packs[index]}.", 0, statuses[sampleId])
            }
        } finally {
            pool.release()
        }
    }
}
