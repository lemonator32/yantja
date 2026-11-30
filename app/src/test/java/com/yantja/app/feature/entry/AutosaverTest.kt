package com.yantja.app.feature.entry

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AutosaverTest {
    @Test
    fun savesOnlyTheLatestValue_afterEditsPause() = runTest {
        val saved = mutableListOf<String>()
        val autosaver = Autosaver<String>(backgroundScope, debounceMillis = 500) { saved += it }

        autosaver.schedule("H")
        advanceTimeBy(200)
        autosaver.schedule("He")
        advanceTimeBy(200)
        autosaver.schedule("Hel")
        advanceTimeBy(499)
        runCurrent()
        assertEquals(emptyList<String>(), saved)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("Hel"), saved)
    }

    @Test
    fun flush_writesPendingValueImmediately_thenRunsFollowUp() = runTest {
        val log = mutableListOf<String>()
        val autosaver = Autosaver<String>(backgroundScope, debounceMillis = 500) { log += "save:$it" }

        autosaver.schedule("draft")
        autosaver.flush { log += "after" }
        runCurrent()

        assertEquals(listOf("save:draft", "after"), log)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("the cancelled debounce must not save twice", listOf("save:draft", "after"), log)
    }

    @Test
    fun flush_withNothingPending_onlyRunsFollowUp() = runTest {
        val log = mutableListOf<String>()
        val autosaver = Autosaver<String>(backgroundScope) { log += "save:$it" }

        autosaver.flush { log += "after" }
        // advanceUntilIdle() ignores backgroundScope work; runCurrent() runs it.
        runCurrent()

        assertEquals(listOf("after"), log)
    }
}
