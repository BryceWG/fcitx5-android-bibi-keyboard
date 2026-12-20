package org.fcitx.fcitx5.android.link

/** Pure token gate for draining a cancelled SpeechRecognizer session. */
internal class SpeechPreemptGate {
    private var lastToken = 0L
    private var currentToken = 0L
    private var pendingToken = 0L

    /** Returns true only when [token] must wait for the prior session to terminate. */
    @Synchronized
    fun begin(token: Long, shouldDrain: Boolean): Boolean {
        if (token <= lastToken) return false

        lastToken = token
        currentToken = token
        pendingToken = if (shouldDrain) token else 0L
        return shouldDrain
    }

    /** Releases the current pending start once; stale or duplicate callbacks do nothing. */
    @Synchronized
    fun onTerminal(token: Long): Boolean {
        if (token == 0L || token != pendingToken || token != currentToken) return false

        pendingToken = 0L
        return true
    }

    /** Clears a pending drain without ever authorizing its start. */
    @Synchronized
    fun onTimeout(token: Long): Boolean {
        if (token == 0L || token != pendingToken || token != currentToken) return false

        pendingToken = 0L
        return true
    }

    /** Cancels the matching request so its later callbacks cannot release a start. */
    @Synchronized
    fun cancel(token: Long) {
        if (token == 0L || token != currentToken) return

        currentToken = 0L
        pendingToken = 0L
    }

    @Synchronized
    fun isPending(token: Long): Boolean = token != 0L && token == pendingToken
}
