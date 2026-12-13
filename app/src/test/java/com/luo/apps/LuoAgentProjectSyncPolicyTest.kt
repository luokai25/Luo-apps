package com.luo.apps

import org.junit.Assert.assertThrows
import org.junit.Test

class LuoAgentProjectSyncPolicyTest {
    @Test
    fun acceptsUniqueChangePaths() {
        validateAgentChangeBatch(
            listOf(
                LuoAgentChange("src/Main.kt", "modified", 120, "base", "current"),
                LuoAgentChange("README.md", "added", 40, null, "current")
            )
        )
    }

    @Test
    fun rejectsDuplicatePathsBeforeAnyWriteCanStart() {
        assertThrows(IllegalArgumentException::class.java) {
            validateAgentChangeBatch(
                listOf(
                    LuoAgentChange("src/Main.kt", "modified", 120, "base", "current"),
                    LuoAgentChange("src/Main.kt", "deleted", 0, "base", null)
                )
            )
        }
    }

    @Test
    fun rejectsChangeSetsAboveTheBoundedLimit() {
        val changes = (1..401).map {
            LuoAgentChange("file-$it.txt", "added", 1, null, "current")
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateAgentChangeBatch(changes)
        }
    }
    @Test
    fun acceptsOnlyTheReviewedRemoteContentHash() {
        val bytes = "reviewed output".toByteArray()
        val expected = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        org.junit.Assert.assertTrue(matchesAgentReviewedHash(bytes, expected))
        org.junit.Assert.assertFalse(matchesAgentReviewedHash("changed output".toByteArray(), expected))
        org.junit.Assert.assertFalse(matchesAgentReviewedHash(bytes, null))
    }

}
