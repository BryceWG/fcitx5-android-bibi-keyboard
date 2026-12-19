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
}
