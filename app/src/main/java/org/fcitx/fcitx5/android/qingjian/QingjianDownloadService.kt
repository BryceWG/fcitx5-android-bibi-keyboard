/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.daemon.FcitxDaemon

class QingjianDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var generation = 0L
    private var running = false
    private var currentModelId: String? = null
    private var currentControl: QingjianDownloadControl? = null

    override fun onCreate() {
        super.onCreate()
        QingjianDownloadNotifications.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DOWNLOAD -> startDownload(intent.getStringExtra(QingjianDownloadNotifications.EXTRA_MODEL_ID))
            QingjianDownloadNotifications.ACTION_CANCEL ->
                cancelDownload(intent.getStringExtra(QingjianDownloadNotifications.EXTRA_MODEL_ID))
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startDownload(modelId: String?) {
        if (modelId == null || currentControl != null) return
        val model = try {
            loadQingjianCatalog(this).models.firstOrNull { it.id == modelId }
        } catch (_: Exception) {
            null
        } ?: run {
            QingjianDownloadState.idle()
            stopSelf()
            return
        }
        val userDir = QingjianModelStore.userDir(this)
        val activeGeneration = ++generation
        val control = QingjianDownloadControl()
        currentControl = control
        currentModelId = modelId
        running = true
        QingjianDownloadState.start(modelId, model.bytes)
        val initial = QingjianDownloadNotifications.progress(this, model, 0, model.bytes)
        try {
            ServiceCompat.startForeground(
                this,
                QingjianDownloadNotifications.NOTIFICATION_ID,
                initial,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                },
            )
        } catch (error: Exception) {
            running = false
            currentModelId = null
            currentControl = null
            QingjianDownloadState.finish(modelId, QingjianDownloadStatus.FAILED, error.message)
            QingjianDownloadNotifications.notify(
                this,
                QingjianDownloadNotifications.failed(this, model, error.message),
            )
            stopSelf()
            return
        }
        job = scope.launch {
            fun current() = generation == activeGeneration
            var lastNotify = 0L
            try {
                val source = QingjianSettingsStore.downloadSource(userDir)
                val hosts = QingjianDownloadSource.hosts(source)
                QingjianModelDownloader(userDir, hosts).install(
                    model,
                    cancelled = { control.isCancelled || !isActive },
                    control = control,
                ) { done, total ->
                    if (!current()) return@install
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNotify >= 500 || done >= total) {
                        lastNotify = now
                        QingjianDownloadState.progress(modelId, done, total)
                        QingjianDownloadNotifications.notify(
                            this@QingjianDownloadService,
                            QingjianDownloadNotifications.progress(
                                this@QingjianDownloadService,
                                model,
                                done,
                                total,
                            ),
                        )
                    }
                }
                if (!current()) return@launch
                QingjianModelStore.writeSelection(userDir, model)
                try {
                    FcitxDaemon.restartFcitx()
                } catch (_: Exception) {
                    // The model stays installed; the next fcitx start will pick it up.
                }
                if (!current()) return@launch
                QingjianDownloadState.finish(modelId, QingjianDownloadStatus.SUCCEEDED)
                QingjianDownloadNotifications.notify(
                    this@QingjianDownloadService,
                    QingjianDownloadNotifications.completed(this@QingjianDownloadService, model),
                )
                ServiceCompat.stopForeground(this@QingjianDownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
            } catch (error: CancellationException) {
                if (current()) {
                    QingjianDownloadState.finish(modelId, QingjianDownloadStatus.CANCELLED)
                    QingjianDownloadNotifications.cancelNotification(this@QingjianDownloadService)
                    ServiceCompat.stopForeground(this@QingjianDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
                throw error
            } catch (error: Exception) {
                if (current()) {
                    QingjianDownloadState.finish(
                        modelId,
                        QingjianDownloadStatus.FAILED,
                        error.message,
                    )
                    QingjianDownloadNotifications.notify(
                        this@QingjianDownloadService,
                        QingjianDownloadNotifications.failed(
                            this@QingjianDownloadService,
                            model,
                            error.message,
                        ),
                    )
                    ServiceCompat.stopForeground(this@QingjianDownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                }
            } finally {
                if (current()) {
                    running = false
                    currentModelId = null
                    currentControl = null
                    job = null
                    stopSelf()
                }
            }
        }
    }

    private fun cancelDownload(modelId: String?) {
        if (modelId != null && currentModelId != null && currentModelId != modelId) return
        if (running) {
            val id = currentModelId
            currentControl?.cancel()
            job?.cancel()
            currentControl = null
            running = false
            currentModelId = null
            id?.let { QingjianDownloadState.finish(it, QingjianDownloadStatus.CANCELLED) }
            QingjianDownloadNotifications.cancelNotification(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } else {
            QingjianDownloadState.idle()
            QingjianDownloadNotifications.cancelNotification(this)
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (running) {
            ++generation
            currentControl?.cancel()
            job?.cancel()
            currentModelId?.let { QingjianDownloadState.finish(it, QingjianDownloadStatus.CANCELLED) }
            currentControl = null
            running = false
            currentModelId = null
            QingjianDownloadNotifications.cancelNotification(this)
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_DOWNLOAD = "org.fcitx.fcitx5.android.qingjian.DOWNLOAD_MODEL"
    }
}
