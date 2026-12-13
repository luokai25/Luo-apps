package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoAppModuleVersionTest {
    @Test fun comparesNumericComponentsWithoutLexicographicMistakes() {
        assertTrue(LuoAppModuleVersion.compare("1.9.9", "1.10.0") < 0)
        assertTrue(LuoAppModuleVersion.compare("2.0.0", "10.0.0") < 0)
    }

    @Test fun releaseHasHigherPrecedenceThanPrerelease() {
        assertTrue(LuoAppModuleVersion.compare("1.0.0-rc.2", "1.0.0") < 0)
        assertTrue(LuoAppModuleVersion.compare("1.0.0-alpha", "1.0.0-alpha.1") < 0)
    }

    @Test fun prereleaseIdentifiersFollowSemverOrdering() {
        assertTrue(LuoAppModuleVersion.compare("1.0.0-alpha.2", "1.0.0-alpha.10") < 0)
        assertTrue(LuoAppModuleVersion.compare("1.0.0-alpha", "1.0.0-beta") < 0)
        assertTrue(LuoAppModuleVersion.compare("1.0.0-1", "1.0.0-alpha") < 0)
    }

    @Test fun buildMetadataDoesNotChangePrecedence() {
        assertEquals(0, LuoAppModuleVersion.compare("1.2.3+build.1", "1.2.3+build.9"))
    }

    @Test fun rejectsInvalidSemverAndLeadingZeroPrereleaseNumbers() {
        for (value in listOf("01.0.0", "1.0", "1.0.0-01", "v1.0.0")) {
            try {
                LuoAppModuleVersion.compare(value, "1.0.0")
                throw AssertionError("Expected invalid version: $value")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun upgradePolicyRequiresStrictlyHigherPrecedence() {
        assertTrue(LuoAppModuleVersion.isUpgrade("1.0.0", "1.0.1"))
        assertFalse(LuoAppModuleVersion.isUpgrade("1.0.0", "1.0.0"))
        assertFalse(LuoAppModuleVersion.isUpgrade("1.1.0", "1.0.9"))
    }
}
