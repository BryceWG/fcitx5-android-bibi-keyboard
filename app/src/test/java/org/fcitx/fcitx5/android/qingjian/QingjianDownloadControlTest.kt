package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class QingjianDownloadControlTest {
    private class FakeConnection : HttpURLConnection(URL("http://localhost/")) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy(): Boolean = false
    }

    @Test
    fun cancelDisconnectsAnAttachedConnection() {
        val control = QingjianDownloadControl()
        val connection = FakeConnection()
        assertFalse(control.isCancelled)
        control.attach(connection)
        control.cancel()
        assertTrue(control.isCancelled)
        assertTrue(connection.disconnected)
        control.cancel()
        assertTrue(control.isCancelled)
    }

    @Test
    fun attachAfterCancelDisconnectsImmediately() {
        val control = QingjianDownloadControl()
        control.cancel()
        val connection = FakeConnection()
        control.attach(connection)
        assertTrue(connection.disconnected)
        control.detach(connection)
        assertTrue(control.isCancelled)
    }
}
