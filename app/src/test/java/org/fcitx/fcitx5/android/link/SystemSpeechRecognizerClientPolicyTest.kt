package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSpeechRecognizerClientPolicyTest {
    @Test
    fun onlySameRecognizerDrainsAnActiveOrCancelledSession() {
        assertTrue(shouldDrainSpeechRecognizer(hadActiveSession = true, sameRecognizer = true, cancelInFlight = false))
        assertTrue(shouldDrainSpeechRecognizer(hadActiveSession = false, sameRecognizer = true, cancelInFlight = true))
        assertFalse(shouldDrainSpeechRecognizer(hadActiveSession = false, sameRecognizer = true, cancelInFlight = false))
        assertFalse(shouldDrainSpeechRecognizer(hadActiveSession = true, sameRecognizer = false, cancelInFlight = false))
        assertFalse(shouldDrainSpeechRecognizer(hadActiveSession = false, sameRecognizer = false, cancelInFlight = true))
    }

    @Test
    fun drainTerminalCanReleaseOnlyItsBoundPendingRequest() {
        assertTrue(canReleaseSpeechDrainWaiter(
            boundToken = 7L,
            currentPendingToken = 7L,
            boundRequestId = 12L,
            currentRequestId = 12L,
            hasPendingStart = true
        ))
        assertFalse(canReleaseSpeechDrainWaiter(
            boundToken = 7L,
            currentPendingToken = 8L,
            boundRequestId = 12L,
            currentRequestId = 13L,
            hasPendingStart = true
        ))
        assertFalse(canReleaseSpeechDrainWaiter(
            boundToken = 7L,
            currentPendingToken = 7L,
            boundRequestId = 12L,
            currentRequestId = 13L,
            hasPendingStart = true
        ))
        assertFalse(canReleaseSpeechDrainWaiter(
            boundToken = 7L,
            currentPendingToken = 7L,
            boundRequestId = 12L,
            currentRequestId = 12L,
            hasPendingStart = false
        ))
    }
}
