package com.luo.apps

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class LuoSfzParserTest {
    @Test
    fun parsesMultipleRegionsAndVelocityRanges() {
        val sfz = """
            <group> lovel=1 hivel=90
            <region> sample=Samples/Piano_C4.ogg lokey=60 hikey=63 pitch_keycenter=60
            <region> sample=Samples/Piano_E4.ogg lokey=64 hikey=67 pitch_keycenter=64 lovel=91 hivel=127
        """.trimIndent()
        val regions = LuoSfzParser.parse(sfz)
        assertEquals(2, regions.size)
        assertEquals(60, regions[0].rootKey)
        assertEquals(1, regions[0].lowVelocity)
        assertEquals(90, regions[0].highVelocity)
        assertEquals(91, regions[1].lowVelocity)
    }

    @Test
    fun ignoresInvalidOrIncompleteRegions() {
        val regions = LuoSfzParser.parse("""
            <region> lokey=60 hikey=64
            <region> sample=bad.ogg lokey=90 hikey=20
            <region> sample=good.ogg lokey=40 hikey=70 pitch_keycenter=55
        """.trimIndent())
        assertEquals(1, regions.size)
        assertEquals("good.ogg", regions.single().sample)
    }

    @Test
    fun masterChannelRoutingIsInheritedByGroupsAndRegions() {
        val bank = LuoSfzSampleBank(LuoSfzParser.parse("""
            <master> lochan=1 hichan=1
            <group> lovel=1 hivel=127
            <region> key=60 sample=channel-one.ogg
            <master> lochan=2 hichan=2
            <group> lovel=1 hivel=127
            <region> key=60 sample=channel-two.ogg
        """.trimIndent()))
        assertEquals("channel-one.ogg", bank.regionFor(60, 96)?.sample)
        assertEquals(listOf("channel-one.ogg"), bank.regionsFor(60).map { it.sample })
    }

    @Test
    fun regionChannelSettingsOverrideMasterRouting() {
        val regions = LuoSfzParser.parse("""
            <master> lochan=1 hichan=1
            <region> key=60 lochan=2 hichan=2 sample=channel-two.ogg
        """.trimIndent())
        assertEquals(2, regions.single().lowChannel)
        assertEquals(2, regions.single().highChannel)
    }

    @Test
    fun sampleBankHonorsExplicitStringChannelsAndDefaultsToChannelOne() {
        val regions = listOf(
            LuoSfzRegion("channel-two.ogg", 40, 60, 40, 1, 127, "ogg/", 2, 2),
            LuoSfzRegion("channel-one.ogg", 40, 60, 40, 1, 127, "ogg/", 1, 1)
        )
        val bank = LuoSfzSampleBank(regions)
        assertEquals("channel-one.ogg", bank.regionFor(48, 96)?.sample)
        assertEquals("channel-two.ogg", bank.regionFor(48, 96, 2)?.sample)
        assertEquals(listOf("channel-two.ogg"), bank.regionsForChannel(48, 2).map { it.sample })
        assertEquals(emptyList<LuoSfzRegion>(), bank.regionsForChannel(48, 3))
    }

    @Test
    fun readsControlDefaultPathAndResolvesBundledAssetSafely() {
        val regions = LuoSfzParser.parse("""
            <control> default_path=ogg/
            <group> lovel=1 hivel=127
            <region> key=60 sample=Piano_C4.ogg
        """.trimIndent())
        val region = regions.single()
        assertEquals("ogg/Piano_C4.ogg", LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath))
        assertNull(LuoSfzParser.resolveAssetPath("../escape.ogg", "ogg/"))
        assertNull(LuoSfzParser.resolveAssetPath("/absolute.ogg", "ogg/"))
    }

    @Test
    fun parsesExactKeyRegionsAndDefaultSampleDirectory() {
        val regions = LuoSfzParser.parse("""
            <global> default_path=ogg/
            <region> key=40 sample=LowE.ogg
        """.trimIndent())
        assertEquals(40, regions.single().lowKey)
        assertEquals(40, regions.single().highKey)
        assertEquals(40, regions.single().rootKey)
        assertEquals("ogg/", regions.single().defaultPath)
    }

    @Test
    fun sampleBankExposesEveryVelocityLayerForSamplePreloading() {
        val bank = LuoSfzSampleBank(
            listOf(
                LuoSfzRegion("soft.ogg", 48, 72, 60, 1, 42),
                LuoSfzRegion("medium.ogg", 48, 72, 60, 43, 85),
                LuoSfzRegion("loud.ogg", 48, 72, 60, 86, 127)
            )
        )
        assertEquals(listOf("soft.ogg", "medium.ogg", "loud.ogg"), bank.regionsFor(60).map { it.sample })
        assertEquals(listOf(1, 43, 86), bank.regionsFor(60).map { it.lowVelocity })
        assertEquals(emptyList<LuoSfzRegion>(), bank.regionsFor(80))
    }

    @Test
    fun sampleBankSelectsVelocityLayersAndMapsPitch() {
        val bank = LuoSfzSampleBank(
            listOf(
                LuoSfzRegion("soft.ogg", 48, 72, 60, 1, 80),
                LuoSfzRegion("loud.ogg", 48, 72, 60, 81, 127)
            )
        )
        assertEquals("soft.ogg", bank.regionFor(60, 64)?.sample)
        assertEquals("loud.ogg", bank.regionFor(60, 110)?.sample)
        assertNull(bank.regionFor(40, 110))
        assertEquals(1f, bank.playbackRate(60, bank.regionFor(60, 64)!!), 0.001f)
        assertEquals(2f, bank.playbackRate(72, bank.regionFor(72, 64)!!), 0.001f)
    }

    @Test
    fun playbackRateMapsRootPitchAndStaysWithinSoundPoolLimits() {
        val bank = LuoSfzSampleBank(listOf(LuoSfzRegion("root.ogg", 36, 84, 60, 1, 127)))
        val region = bank.regionFor(60, 96)!!
        assertEquals(1f, bank.playbackRate(60, region), 0.001f)
        assertEquals(2f, bank.playbackRate(72, region), 0.001f)
        assertEquals(0.5f, bank.playbackRate(48, region), 0.001f)
        assertEquals(2f, bank.playbackRate(84, region), 0.001f)
    }

    @Test
    fun parsesCuratedMarimbaRootZonesAndVelocityLayers() {
        val bank = LuoSfzSampleBank(LuoSfzParser.parse("""
            <control> default_path=wav/
            <group> lovel=1 hivel=42
            <region> lokey=57 hikey=63 pitch_keycenter=60 sample=Marimba_C4_soft.wav
            <group> lovel=43 hivel=85
            <region> lokey=57 hikey=63 pitch_keycenter=60 sample=Marimba_C4_med.wav
            <group> lovel=86 hivel=127
            <region> lokey=57 hikey=63 pitch_keycenter=60 sample=Marimba_C4_loud.wav
        """.trimIndent()))
        assertEquals("Marimba_C4_med.wav", bank.regionFor(61, 80)?.sample)
        assertEquals("Marimba_C4_loud.wav", bank.regionFor(61, 96)?.sample)
        assertEquals(60, bank.regionFor(61, 96)?.rootKey)
        assertEquals("wav/Marimba_C4_loud.wav", LuoSfzParser.resolveAssetPath(bank.regionFor(61, 96)!!.sample, "wav/"))
    }

    @Test
    fun rotatesAcrossMatchingRoundRobinRegionsWithinOneVelocityLayer() {
        val bank = LuoSfzSampleBank(LuoSfzParser.parse("""
            <control> default_path=wav/
            <group> lovel=64 hivel=127
            <region> key=54 sample=Darbuka_3_vl2_rr1.wav
            <region> key=54 sample=Darbuka_3_vl2_rr2.wav
        """.trimIndent()))
        assertEquals(
            listOf("Darbuka_3_vl2_rr1.wav", "Darbuka_3_vl2_rr2.wav"),
            bank.regionsFor(54, 96).map { it.sample }
        )
        assertEquals("Darbuka_3_vl2_rr1.wav", bank.regionFor(54, 96)?.sample)
    }

    @Test
    fun parsesFiveDarbukaPadsAndTwoVelocityLayers() {
        val bank = LuoSfzSampleBank(LuoSfzParser.parse("""
            <control> default_path=wav/
            <group> lovel=1 hivel=63
            <region> key=48 sample=Darbuka_1_vl1.wav
            <region> key=51 sample=Darbuka_2_vl1.wav
            <region> key=54 sample=Darbuka_3_vl1.wav
            <region> key=57 sample=Darbuka_4_vl1.wav
            <region> key=60 sample=Darbuka_5_vl1.wav
            <group> lovel=64 hivel=127
            <region> key=48 sample=Darbuka_1_vl2.wav
            <region> key=51 sample=Darbuka_2_vl2.wav
            <region> key=54 sample=Darbuka_3_vl2.wav
            <region> key=57 sample=Darbuka_4_vl2.wav
            <region> key=60 sample=Darbuka_5_vl2.wav
        """.trimIndent()))
        assertEquals("Darbuka_3_vl2.wav", bank.regionFor(54, 96)?.sample)
        assertEquals("Darbuka_5_vl1.wav", bank.regionFor(60, 40)?.sample)
    }

    @Test
    fun sampleResolverRejectsTraversalAndAcceptsPackFiles() {
        val root = Files.createTempDirectory("luo-sfz").toFile()
        val samples = root.resolve("Samples").apply { mkdirs() }
        val sample = samples.resolve("C4.ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val outside = root.parentFile.resolve("outside.ogg").apply { writeBytes(byteArrayOf(4)) }
        try {
            assertEquals(sample.canonicalFile, LuoSfzParser.resolveSample(root, "Samples/C4.ogg"))
            assertNull(LuoSfzParser.resolveSample(root, "../outside.ogg"))
            assertNull(LuoSfzParser.resolveSample(root, outside.absolutePath))
        } finally {
            root.deleteRecursively()
            outside.delete()
        }
    }
}
