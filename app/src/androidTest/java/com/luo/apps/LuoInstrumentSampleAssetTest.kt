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

@RunWith(AndroidJUnit4::class)
class LuoInstrumentSampleAssetTest {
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
                context.assets.openFd(assetPath).use { descriptor -> pool.load(descriptor, 1) }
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
