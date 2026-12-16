package com.luo.apps

import java.io.File

internal data class LuoSfzRegion(
    val sample: String,
    val lowKey: Int,
    val highKey: Int,
    val rootKey: Int,
    val lowVelocity: Int,
    val highVelocity: Int
)

internal class LuoSfzSampleBank(private val regions: List<LuoSfzRegion>) {
    fun regionFor(note: Int, velocity: Int): LuoSfzRegion? {
        if (note !in 0..127 || velocity !in 1..127) return null
        return regions.asSequence()
            .filter { note in it.lowKey..it.highKey && velocity in it.lowVelocity..it.highVelocity }
            .minByOrNull { it.highVelocity - it.lowVelocity }
    }

    fun playbackRate(note: Int, region: LuoSfzRegion): Float {
        if (note !in 0..127) return 1f
        return 2.0.pow((note - region.rootKey) / 12.0).toFloat().coerceIn(0.25f, 4f)
    }

    private fun Double.pow(power: Double): Double = kotlin.math.exp(kotlin.math.ln(this) * power)
}

internal object LuoSfzParser {
    private val tokenPattern = Regex("""<[^>]+>|[A-Za-z][A-Za-z0-9_]*=(?:"[^"]*"|'[^']*'|[^\s]+)""")

    fun parse(source: String): List<LuoSfzRegion> {
        val global = linkedMapOf<String, String>()
        var group = linkedMapOf<String, String>()
        var region: MutableMap<String, String>? = null
        var activeSection = "global"
        val regions = mutableListOf<LuoSfzRegion>()

        fun finishRegion() {
            val values = region ?: return
            val sample = values["sample"]?.trim('"', '\'').orEmpty()
            val lowKey = values["lokey"]?.toIntOrNull() ?: 0
            val highKey = values["hikey"]?.toIntOrNull() ?: 127
            val rootKey = values["pitch_keycenter"]?.toIntOrNull()
                ?: values["key"]?.toIntOrNull()
                ?: 60
            val lowVelocity = values["lovel"]?.toIntOrNull() ?: 0
            val highVelocity = values["hivel"]?.toIntOrNull() ?: 127
            if (sample.isNotBlank() && lowKey in 0..127 && highKey in lowKey..127 &&
                rootKey in 0..127 && lowVelocity in 0..127 && highVelocity in lowVelocity..127
            ) {
                regions += LuoSfzRegion(sample, lowKey, highKey, rootKey, lowVelocity, highVelocity)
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
                                putAll(group)
                            }
                            activeSection = "region"
                        }
                        "group" -> {
                            finishRegion()
                            group = linkedMapOf()
                            activeSection = "group"
                        }
                        "global" -> {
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
                        "group" -> group[key] = value
                        "global" -> global[key] = value
                    }
                }
            }
        }
        finishRegion()
        return regions
    }

    fun resolveSample(packRoot: File, relativeSample: String): File? {
        if (relativeSample.isBlank() || File(relativeSample).isAbsolute) return null
        return runCatching {
            val root = packRoot.canonicalFile
            val candidate = File(root, relativeSample).canonicalFile
            val insideRoot = candidate.path.startsWith(root.path + File.separator)
            if (insideRoot && candidate.isFile) candidate else null
        }.getOrNull()
    }
}
