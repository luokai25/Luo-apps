package com.luo.apps

/**
 * Small, strict SemVer 2.0 comparator used to prevent accidental module downgrades.
 * Build metadata does not affect precedence; prerelease identifiers follow SemVer rules.
 */
internal object LuoAppModuleVersion {
    private val pattern = Regex(
        "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)" +
            "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?" +
            "(?:\\+([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?$"
    )

    private data class Parsed(
        val major: java.math.BigInteger,
        val minor: java.math.BigInteger,
        val patch: java.math.BigInteger,
        val prerelease: List<String>?
    )

    private fun parse(value: String): Parsed {
        val match = pattern.matchEntire(value)
            ?: throw IllegalArgumentException("Version must follow Semantic Versioning 2.0.0.")
        val pre = match.groupValues[4].takeIf { it.isNotEmpty() }?.split(".")
        require(pre == null || pre.none { it.length > 1 && it.all(Char::isDigit) && it.startsWith("0") }) {
            "Numeric prerelease identifiers cannot contain leading zeroes."
        }
        return Parsed(
            match.groupValues[1].toBigInteger(),
            match.groupValues[2].toBigInteger(),
            match.groupValues[3].toBigInteger(),
            pre
        )
    }

    fun compare(left: String, right: String): Int {
        val a = parse(left)
        val b = parse(right)
        a.major.compareTo(b.major).takeIf { it != 0 }?.let { return it }
        a.minor.compareTo(b.minor).takeIf { it != 0 }?.let { return it }
        a.patch.compareTo(b.patch).takeIf { it != 0 }?.let { return it }
        if (a.prerelease == null && b.prerelease == null) return 0
        if (a.prerelease == null) return 1
        if (b.prerelease == null) return -1
        for (index in 0 until minOf(a.prerelease.size, b.prerelease.size)) {
            val x = a.prerelease[index]
            val y = b.prerelease[index]
            if (x == y) continue
            val xn = x.all(Char::isDigit)
            val yn = y.all(Char::isDigit)
            val result = when {
                xn && yn -> x.toBigInteger().compareTo(y.toBigInteger())
                xn -> -1
                yn -> 1
                else -> x.compareTo(y)
            }
            if (result != 0) return result
        }
        return a.prerelease.size.compareTo(b.prerelease.size)
    }

    fun isUpgrade(installed: String, candidate: String): Boolean =
        compare(candidate, installed) > 0
}
