package org.fcitx.fcitx5.android.qingjian

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QingjianDownloadStateTest {
    @After
    fun cleanup() {
        QingjianDownloadState.idle()
    }

    @Test
    fun progressAndFinishFollowTheActiveModel() {
        QingjianDownloadState.start("model-a", 100)
        QingjianDownloadState.progress("model-a", 50, 100)
        assertEquals(50L, QingjianDownloadState.state.value.downloaded)
        assertEquals(QingjianDownloadStatus.RUNNING, QingjianDownloadState.state.value.status)

        QingjianDownloadState.progress("model-b", 90, 100)
        assertEquals(50L, QingjianDownloadState.state.value.downloaded)

        QingjianDownloadState.finish("model-a", QingjianDownloadStatus.FAILED, "boom")
        assertEquals(QingjianDownloadStatus.FAILED, QingjianDownloadState.state.value.status)
        assertEquals("boom", QingjianDownloadState.state.value.error)

        QingjianDownloadState.progress("model-a", 100, 100)
        assertEquals(50L, QingjianDownloadState.state.value.downloaded)

        QingjianDownloadState.idle()
        assertNull(QingjianDownloadState.state.value.modelId)
        assertEquals(QingjianDownloadStatus.IDLE, QingjianDownloadState.state.value.status)
    }

    @Test
    fun oldAttemptCannotOverwriteNewAttempt() {
        QingjianDownloadState.idle()
        QingjianDownloadState.start("zhiyi-flash", 100, attempt = 2)
        QingjianDownloadState.finish("zhiyi-flash", QingjianDownloadStatus.CANCELLED, attempt = 1)
        assertEquals(QingjianDownloadStatus.RUNNING, QingjianDownloadState.state.value.status)
        QingjianDownloadState.progress("zhiyi-flash", 10, 100, attempt = 1)
        assertEquals(0L, QingjianDownloadState.state.value.downloaded)
        QingjianDownloadState.finish("zhiyi-flash", QingjianDownloadStatus.SUCCEEDED, attempt = 2)
        assertEquals(QingjianDownloadStatus.SUCCEEDED, QingjianDownloadState.state.value.status)
        QingjianDownloadState.idle()
    }
}
