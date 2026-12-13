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
}
