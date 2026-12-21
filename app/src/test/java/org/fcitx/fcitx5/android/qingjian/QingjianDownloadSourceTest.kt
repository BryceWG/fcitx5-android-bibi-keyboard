package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertEquals
import org.junit.Test

class QingjianDownloadSourceTest {
    @Test
    fun autoPrefersGithubThenFallsBackToGitee() {
        val hosts = QingjianDownloadSource.hosts("auto")
        assertEquals(2, hosts.size)
        assertEquals(QingjianDownloadSource.GITHUB_BASE, hosts[0])
        assertEquals(QingjianDownloadSource.GITEE_BASE, hosts[1])
    }

    @Test
    fun explicitSourcesUseOnlyTheirHost() {
        assertEquals(listOf(QingjianDownloadSource.GITHUB_BASE), QingjianDownloadSource.hosts("github"))
        assertEquals(listOf(QingjianDownloadSource.GITEE_BASE), QingjianDownloadSource.hosts("gitee"))
    }

    @Test
    fun unknownSourceFallsBackToAuto() {
        assertEquals(QingjianDownloadSource.hosts("auto"), QingjianDownloadSource.hosts("mirror"))
    }
}
