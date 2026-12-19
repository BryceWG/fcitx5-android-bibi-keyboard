package org.fcitx.fcitx5.android.link

internal class SpeechSessionGate {
    private var nextToken = 0L

    @Volatile
    var activeToken: Long = 0L
        private set

    @Synchronized
    fun begin(): Long {
        activeToken = ++nextToken
        return activeToken
    }

    @Synchronized
    fun end() {
        nextToken++
        activeToken = 0L
    }

    @Synchronized
    fun isActive(token: Long): Boolean = token != 0L && token == activeToken
}
