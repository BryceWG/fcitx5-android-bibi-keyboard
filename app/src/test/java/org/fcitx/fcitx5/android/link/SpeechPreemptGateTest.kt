package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPreemptGateTest {
    @Test
    fun freshStartDoesNotWaitAndDrainWaitsForTerminal() {
        val gate = SpeechPreemptGate()

        assertFalse(gate.begin(1L, shouldDrain = false))
        assertFalse(gate.isPending(1L))
        assertTrue(gate.begin(2L, shouldDrain = true))
        assertTrue(gate.isPending(2L))
    }

    @Test
    fun firstTerminalReleasesPendingStartOnlyOnce() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(1L, shouldDrain = true))

        assertTrue(gate.onTerminal(1L))
        assertFalse(gate.onTerminal(1L))
        assertFalse(gate.isPending(1L))
    }

    @Test
    fun timeoutFailsClosedOnceAndLateTerminalCannotReleaseStart() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(1L, shouldDrain = true))

        assertTrue(gate.onTimeout(1L))
        assertFalse(gate.onTimeout(1L))
        assertFalse(gate.onTerminal(1L))
        assertFalse(gate.isPending(1L))
    }

    @Test
    fun cancelClearsPendingDrainAndItsCallbacksAreIgnored() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(1L, shouldDrain = true))

        gate.cancel(1L)

        assertFalse(gate.isPending(1L))
        assertFalse(gate.onTerminal(1L))
        assertFalse(gate.onTimeout(1L))
    }

    @Test
    fun newTokenInvalidatesOldTerminalAndOnlyCurrentDrainCanRelease() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(1L, shouldDrain = true))
        assertTrue(gate.begin(2L, shouldDrain = true))

        assertFalse(gate.onTerminal(1L))
        assertTrue(gate.isPending(2L))
        assertTrue(gate.onTerminal(2L))
    }

    @Test
    fun staleOrDuplicateTokensAreRejected() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(2L, shouldDrain = true))

        assertFalse(gate.begin(2L, shouldDrain = true))
        assertFalse(gate.begin(1L, shouldDrain = true))
        assertFalse(gate.onTerminal(1L))
        assertFalse(gate.onTimeout(3L))
        assertTrue(gate.isPending(2L))
    }

    @Test
    fun cancelOrErrorCallbackForOldRequestCannotReleaseNewRequest() {
        val gate = SpeechPreemptGate()
        assertTrue(gate.begin(1L, shouldDrain = true))
        assertTrue(gate.begin(2L, shouldDrain = true))

        assertFalse(gate.onTerminal(1L))
        assertFalse(gate.onTimeout(1L))
        assertTrue(gate.isPending(2L))
        assertTrue(gate.onTerminal(2L))
    }
}
