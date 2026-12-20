package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AidlVoiceStartGateTest {
    @Test
    fun timeoutRequiresHoldingWithoutConnectionOrSession() {
        val cases = listOf(
            Triple(false, false, 0) to false,
            Triple(false, false, 1) to false,
            Triple(false, true, 0) to false,
            Triple(false, true, 1) to false,
            Triple(true, false, 0) to true,
            Triple(true, false, -1) to true,
            Triple(true, false, 1) to true,
            Triple(true, true, 0) to true,
            Triple(true, true, -1) to true,
            Triple(true, true, 1) to false
        )

        cases.forEach { (inputs, expected) ->
            assertEquals(
                "holding=${inputs.first}, connected=${inputs.second}, session=${inputs.third}",
                expected,
                AidlVoiceStartGate.shouldTimeout(inputs.first, inputs.second, inputs.third)
            )
        }
    }

    @Test
    fun stopUnbindsOnlyWhileRemoteOrSessionIsPending() {
        val cases = listOf(
            Triple(false, 0, true),
            Triple(false, -1, true),
            Triple(false, 1, true),
            Triple(true, 0, true),
            Triple(true, -1, true),
            Triple(true, 1, false)
        )

        cases.forEach { (connected, sessionId, expected) ->
            assertEquals(
                "connected=$connected, session=$sessionId",
                expected,
                AidlVoiceStartGate.shouldUnbindOnStop(connected, sessionId)
            )
        }
    }

    @Test
    fun generationComparisonAcceptsOnlyTheCurrentGeneration() {
        assertTrue(AidlVoiceStartGate.isCurrentGeneration(0L, 0L))
        assertTrue(AidlVoiceStartGate.isCurrentGeneration(7L, 7L))
        assertFalse(AidlVoiceStartGate.isCurrentGeneration(7L, 8L))
        assertFalse(AidlVoiceStartGate.isCurrentGeneration(0L, 8L))
    }

    @Test
    fun callbackMustBelongToCurrentSessionAndEditorGeneration() {
        val inputConnection = Any()
        assertTrue(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 7,
                activeSessionId = 7,
                callbackEditorGeneration = 3L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 3L,
                expectedInputConnection = inputConnection,
                currentInputConnection = inputConnection
            )
        )
        assertFalse(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 6,
                activeSessionId = 7,
                callbackEditorGeneration = 3L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 3L,
                expectedInputConnection = inputConnection,
                currentInputConnection = inputConnection
            )
        )
        assertFalse(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 7,
                activeSessionId = 7,
                callbackEditorGeneration = 2L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 2L,
                expectedInputConnection = inputConnection,
                currentInputConnection = inputConnection
            )
        )
        assertFalse(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 7,
                activeSessionId = 7,
                callbackEditorGeneration = 3L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 4L,
                expectedInputConnection = inputConnection,
                currentInputConnection = inputConnection
            )
        )
        assertFalse(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 7,
                activeSessionId = 7,
                callbackEditorGeneration = 3L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 3L,
                expectedInputConnection = inputConnection,
                currentInputConnection = Any()
            )
        )
        assertTrue(
            AidlVoiceStartGate.isCurrentCallback(
                callbackSessionId = 7,
                activeSessionId = 7,
                callbackEditorGeneration = 3L,
                sessionEditorGeneration = 3L,
                currentEditorGeneration = 3L,
                expectedInputConnection = null,
                currentInputConnection = null
            )
        )
    }

    @Test
    fun staleErrorCallbackMustNotActOnCurrentSessionOwner() {
        val connection = Any()
        val binder = Any()
        val service = Any()

        fun isCurrent(
            callbackSessionId: Int = 7,
            callbackConnectionGeneration: Long = 9L,
            callbackEditorGeneration: Long = 3L,
            expectedConnection: Any = binder,
            expectedService: Any = service,
            expectedInputConnection: Any = connection
        ) = AidlVoiceStartGate.isCurrentErrorCallback(
            callbackSessionId = callbackSessionId,
            activeSessionId = 7,
            callbackConnectionGeneration = callbackConnectionGeneration,
            activeConnectionGeneration = 9L,
            callbackEditorGeneration = callbackEditorGeneration,
            sessionEditorGeneration = 3L,
            currentEditorGeneration = 3L,
            expectedConnection = expectedConnection,
            currentConnection = binder,
            expectedService = expectedService,
            currentService = service,
            expectedInputConnection = expectedInputConnection,
            currentInputConnection = connection
        )

        assertTrue(isCurrent())
        assertFalse(isCurrent(callbackSessionId = 6))
        assertFalse(isCurrent(callbackConnectionGeneration = 8L))
        assertFalse(isCurrent(callbackEditorGeneration = 2L))
        assertFalse(isCurrent(expectedConnection = Any()))
        assertFalse(isCurrent(expectedService = Any()))
        assertFalse(isCurrent(expectedInputConnection = Any()))
    }

    @Test
    fun voicePendingIncludesActiveSessionButNotPostFinalObservation() {
        val cases = listOf(
            Triple(false, false, false),
            Triple(false, true, true),
            Triple(true, false, true),
            Triple(true, true, true)
        )

        cases.forEach { (holding, awaitingResult, expected) ->
            assertEquals(
                "holding=$holding, awaitingResult=$awaitingResult",
                expected,
                AidlVoiceStartGate.isVoiceSessionPending(holding, awaitingResult)
            )
        }
    }
}
