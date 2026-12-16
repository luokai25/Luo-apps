package com.luo.apps

import java.io.File

internal data class LuoSfzRegion(
    val sample: String,
    val lowKey: Int,
    val highKey: Int,
    val rootKey: Int,
    val lowVelocity: Int,
    val highVelocity: Int,
    val defaultPath: String = "",
    val lowChannel: Int = 1,
    val highChannel: Int = 16
)

internal class LuoSfzSampleBank(private val regions: List<LuoSfzRegion>) {
    fun regionsFor(note: Int): List<LuoSfzRegion> = regionsForChannel(note, 1)

    fun regionsForChannel(note: Int, channel: Int): List<LuoSfzRegion> {
        if (note !in 0..127 || channel !in 1..16) return emptyList()
        return regions.filter {
            note in it.lowKey..it.highKey && channel in it.lowChannel..it.highChannel
        }.sortedWith(compareBy<LuoSfzRegion> { it.lowVelocity }.thenBy { it.highVelocity })
    }

    fun regionsFor(note: Int, velocity: Int): List<LuoSfzRegion> = regionsFor(note, velocity, 1)

    fun regionsFor(note: Int, velocity: Int, channel: Int): List<LuoSfzRegion> {
        if (velocity !in 1..127) return emptyList()
        val matching = regionsForChannel(note, channel).filter { velocity in it.lowVelocity.coerceAtLeast(1)..it.highVelocity }
        val narrowestVelocityLayer = matching.minOfOrNull { it.highVelocity - it.lowVelocity } ?: return emptyList()
        return matching.filter { it.highVelocity - it.lowVelocity == narrowestVelocityLayer }
    }

    fun regionFor(note: Int, velocity: Int): LuoSfzRegion? = regionsFor(note, velocity).firstOrNull()

    fun regionFor(note: Int, velocity: Int, channel: Int): LuoSfzRegion? =
        regionsFor(note, velocity, channel).firstOrNull()

    fun playbackRate(note: Int, region: LuoSfzRegion): Float {
        if (note !in 0..127) return 1f
        return 2.0.pow((note - region.rootKey) / 12.0).toFloat().coerceIn(0.5f, 2f)
    }

    private fun Double.pow(power: Double): Double = kotlin.math.exp(kotlin.math.ln(this) * power)
}

internal object LuoSfzParser {
    private val tokenPattern = Regex("""<[^>]+>|[A-Za-z][A-Za-z0-9_]*=(?:"[^"]*"|'[^']*'|[^\s]+)""")

    fun parse(source: String): List<LuoSfzRegion> {
        val global = linkedMapOf<String, String>()
        var master = linkedMapOf<String, String>()
        var group = linkedMapOf<String, String>()
        var region: MutableMap<String, String>? = null
        var activeSection = "global"
        val regions = mutableListOf<LuoSfzRegion>()

        fun finishRegion() {
            val values = region ?: return
            val sample = values["sample"]?.trim('"', '\'').orEmpty()
            val exactKey = values["key"]?.toIntOrNull()
            val lowKey = values["lokey"]?.toIntOrNull() ?: exactKey ?: 0
            val highKey = values["hikey"]?.toIntOrNull() ?: exactKey ?: 127
            val rootKey = values["pitch_keycenter"]?.toIntOrNull() ?: exactKey ?: 60
            val defaultPath = values["default_path"].orEmpty()
            val lowChannel = values["lochan"]?.toIntOrNull() ?: 1
            val highChannel = values["hichan"]?.toIntOrNull() ?: 16
            val lowVelocity = values["lovel"]?.toIntOrNull() ?: 0
            val highVelocity = values["hivel"]?.toIntOrNull() ?: 127
            if (sample.isNotBlank() && lowKey in 0..127 && highKey in lowKey..127 &&
                rootKey in 0..127 && lowVelocity in 0..127 && highVelocity in lowVelocity..127 &&
                lowChannel in 1..16 && highChannel in lowChannel..16
            ) {
                regions += LuoSfzRegion(sample, lowKey, highKey, rootKey, lowVelocity, highVelocity, defaultPath, lowChannel, highChannel)
            }
            region = null
        }

        source.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore("//").substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            tokenPattern.findAll(line).forEach { match ->
                val token = match.value
                if (token.startsWith("<") && token.endsWith(">")) {
                    when (token.substring(1, token.length - 1).lowercase()) {
                        "region" -> {
                            finishRegion()
                            region = LinkedHashMap<String, String>().apply {
                                putAll(global)
                                putAll(master)
                                putAll(group)
                            }
                            activeSection = "region"
                        }
                        "master" -> {
                            finishRegion()
                            master = linkedMapOf()
                            activeSection = "master"
                        }
                        "group" -> {
                            finishRegion()
                            group = linkedMapOf()
                            activeSection = "group"
                        }
                        "global", "control", "master" -> {
                            finishRegion()
                            activeSection = "global"
                        }
                        else -> {
                            finishRegion()
                            activeSection = "ignore"
                        }
                    }
                } else {
                    val separator = token.indexOf('=')
                    if (separator <= 0) return@forEach
                    val key = token.substring(0, separator).lowercase()
                    val value = token.substring(separator + 1).trim('"', '\'')
                    when (activeSection) {
                        "region" -> region?.set(key, value)
                        "master" -> master[key] = value
                        "group" -> group[key] = value
                        "global" -> global[key] = value
                    }
                }
            }
        }
        finishRegion()
        return regions
    }

    fun resolveAssetPath(relativeSample: String, defaultPath: String = ""): String? {
        if (relativeSample.isBlank() || File(relativeSample).isAbsolute || File(defaultPath).isAbsolute) return null
        val segments = (defaultPath.trimEnd('/') + "/" + relativeSample)
            .replace('\\', '/')
            .split('/')
        if (segments.any { it == ".." }) return null
        return segments.filter { it.isNotBlank() && it != "." }.joinToString("/")
    }

    fun resolveSample(packRoot: File, relativeSample: String, defaultPath: String = ""): File? {
        if (relativeSample.isBlank() || File(relativeSample).isAbsolute || File(defaultPath).isAbsolute) return null
        return runCatching {
            val root = packRoot.canonicalFile
            val candidate = File(File(root, defaultPath), relativeSample).canonicalFile
            val insideRoot = candidate.path.startsWith(root.path + File.separator)
            if (insideRoot && candidate.isFile) candidate else null
        }.getOrNull()
    }
}
