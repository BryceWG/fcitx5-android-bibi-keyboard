/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

/** Lets a foreground service interrupt a blocking HTTP read by disconnecting its connection. */
class QingjianDownloadControl {
    private val cancelled = AtomicBoolean(false)

    @Volatile
    private var connection: HttpURLConnection? = null

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
        connection?.disconnect()
    }

    fun attach(connection: HttpURLConnection) {
        this.connection = connection
        if (cancelled.get()) connection.disconnect()
    }

    fun detach(connection: HttpURLConnection) {
        if (this.connection === connection) this.connection = null
    }
}
