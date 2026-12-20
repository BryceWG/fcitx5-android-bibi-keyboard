package org.fcitx.fcitx5.android.link

/** Pure predicates for a pending external AIDL voice start. */
internal object AidlVoiceStartGate {
    fun shouldTimeout(holding: Boolean, remoteConnected: Boolean, sessionId: Int): Boolean =
        holding && (!remoteConnected || sessionId <= 0)

    fun shouldUnbindOnStop(remoteConnected: Boolean, sessionId: Int): Boolean =
        !remoteConnected || sessionId <= 0

    fun isCurrentGeneration(expected: Long, actual: Long): Boolean = expected == actual
}
