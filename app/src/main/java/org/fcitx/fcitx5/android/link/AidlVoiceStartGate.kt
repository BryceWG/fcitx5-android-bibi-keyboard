package org.fcitx.fcitx5.android.link

/** Pure predicates for a pending external AIDL voice start. */
internal object AidlVoiceStartGate {
    fun shouldTimeout(holding: Boolean, remoteConnected: Boolean, sessionId: Int): Boolean =
        holding && (!remoteConnected || sessionId <= 0)

    fun shouldUnbindOnStop(remoteConnected: Boolean, sessionId: Int): Boolean =
        !remoteConnected || sessionId <= 0

    fun isCurrentGeneration(expected: Long, actual: Long): Boolean = expected == actual

    fun isCurrentCallback(
        callbackSessionId: Int,
        activeSessionId: Int,
        callbackEditorGeneration: Long,
        sessionEditorGeneration: Long,
        currentEditorGeneration: Long,
        expectedInputConnection: Any?,
        currentInputConnection: Any?
    ): Boolean = callbackSessionId > 0 && callbackSessionId == activeSessionId &&
        callbackEditorGeneration == sessionEditorGeneration &&
        callbackEditorGeneration == currentEditorGeneration &&
        expectedInputConnection === currentInputConnection

    fun isCurrentErrorCallback(
        callbackSessionId: Int,
        activeSessionId: Int,
        callbackConnectionGeneration: Long,
        activeConnectionGeneration: Long,
        callbackEditorGeneration: Long,
        sessionEditorGeneration: Long,
        currentEditorGeneration: Long,
        expectedConnection: Any?,
        currentConnection: Any?,
        expectedService: Any?,
        currentService: Any?,
        expectedInputConnection: Any?,
        currentInputConnection: Any?
    ): Boolean = isCurrentCallback(
        callbackSessionId = callbackSessionId,
        activeSessionId = activeSessionId,
        callbackEditorGeneration = callbackEditorGeneration,
        sessionEditorGeneration = sessionEditorGeneration,
        currentEditorGeneration = currentEditorGeneration,
        expectedInputConnection = expectedInputConnection,
        currentInputConnection = currentInputConnection
    ) && callbackConnectionGeneration == activeConnectionGeneration &&
        expectedConnection === currentConnection && expectedService === currentService

    fun isVoiceSessionPending(holding: Boolean, awaitingResult: Boolean): Boolean =
        holding || awaitingResult
}
