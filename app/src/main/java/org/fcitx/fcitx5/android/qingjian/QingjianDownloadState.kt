/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class QingjianDownloadStatus {
    IDLE,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

data class QingjianDownloadSnapshot(
    val modelId: String? = null,
    val downloaded: Long = 0,
    val total: Long = 0,
    val status: QingjianDownloadStatus = QingjianDownloadStatus.IDLE,
    val error: String? = null,
    val attempt: Long = 0,
)

/** Process-local download state shared by the foreground service and settings screen. */
object QingjianDownloadState {
    private val _state = MutableStateFlow(QingjianDownloadSnapshot())
    val state: StateFlow<QingjianDownloadSnapshot> = _state.asStateFlow()

    fun start(modelId: String, total: Long, attempt: Long = 0) {
        _state.value = QingjianDownloadSnapshot(
            modelId = modelId,
            downloaded = 0,
            total = total,
            status = QingjianDownloadStatus.RUNNING,
            attempt = attempt,
        )
    }

    fun progress(modelId: String, downloaded: Long, total: Long, attempt: Long = 0) {
        _state.update { current ->
            if (current.modelId == modelId &&
                current.attempt == attempt &&
                current.status == QingjianDownloadStatus.RUNNING
            ) {
                current.copy(downloaded = downloaded, total = total)
            } else {
                current
            }
        }
    }

    fun finish(modelId: String, status: QingjianDownloadStatus, error: String? = null, attempt: Long = 0) {
        _state.update { current ->
            if (current.modelId == modelId && current.attempt == attempt) {
                current.copy(status = status, error = error)
            } else {
                current
            }
        }
    }

    fun idle() {
        _state.value = QingjianDownloadSnapshot()
    }
}
