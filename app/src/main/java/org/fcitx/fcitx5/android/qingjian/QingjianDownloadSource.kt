/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

object QingjianDownloadSource {
    const val AUTO = "auto"
    const val GITHUB = "github"
    const val GITEE = "gitee"

    const val GITHUB_BASE = "https://github.com/qingjian-team/qingjian-models/releases/download"
    const val GITEE_BASE = "https://gitee.com/qingjian-team/qingjian-models/releases/download"

    val values = listOf(AUTO, GITHUB, GITEE)

    fun normalize(source: String): String = source.takeIf { it in values } ?: AUTO

    fun hosts(source: String): List<String> = when (normalize(source)) {
        GITHUB -> listOf(GITHUB_BASE)
        GITEE -> listOf(GITEE_BASE)
        else -> listOf(GITHUB_BASE, GITEE_BASE)
    }
}
