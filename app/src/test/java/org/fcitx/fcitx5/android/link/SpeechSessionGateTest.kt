package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSessionGateTest {
    @Test
    fun beginIssuesFreshActiveTokenAndEndInvalidatesIt() {
        val gate = SpeechSessionGate()
        assertEquals(0L, gate.activeToken)
        val first = gate.begin()
        assertEquals(first, gate.activeToken)
        assertTrue(gate.isActive(first))
        assertFalse(gate.isActive(0L))
        assertFalse(gate.isActive(first + 1))

        gate.end()
        assertEquals(0L, gate.activeToken)
        assertFalse(gate.isActive(first))

        val second = gate.begin()
        assertTrue(second != first)
        assertTrue(gate.isActive(second))
        assertFalse(gate.isActive(first))
    }

    @Test
    fun doubleEndIsSafeAndStaleTokensStayInactive() {
        val gate = SpeechSessionGate()
        val first = gate.begin()
        gate.end()
        gate.end()
        assertFalse(gate.isActive(first))
        val second = gate.begin()
        assertTrue(gate.isActive(second))
    }

    @Test
    fun repeatedCyclesNeverReactivateStaleTokens() {
        val gate = SpeechSessionGate()
        val tokens = mutableListOf<Long>()
        repeat(4) {
            tokens += gate.begin()
            gate.end()
        }
        assertEquals(tokens.size, tokens.toSet().size)
        tokens.forEach { assertFalse(gate.isActive(it)) }

        val active = gate.begin()
        assertTrue(gate.isActive(active))
        tokens.forEach { assertFalse(gate.isActive(it)) }
        gate.end()
    }

    @Test
    fun endBeforeBeginIsSafe() {
        val gate = SpeechSessionGate()
        gate.end()
        assertEquals(0L, gate.activeToken)
        val token = gate.begin()
        assertTrue(gate.isActive(token))
        gate.end()
    }
}
