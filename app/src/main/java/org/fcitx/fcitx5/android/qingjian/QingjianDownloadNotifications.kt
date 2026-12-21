/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute

object QingjianDownloadNotifications {
    const val CHANNEL_ID = "qingjian_downloads"
    const val NOTIFICATION_ID = 2001
    const val ACTION_CANCEL = "org.fcitx.fcitx5.android.qingjian.CANCEL_DOWNLOAD"
    const val EXTRA_MODEL_ID = "model_id"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.qingjian_download_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.qingjian_download_channel_summary)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun progress(context: Context, model: QingjianModel, downloaded: Long, total: Long): Notification {
        val percent = if (total <= 0) 0 else ((downloaded * 100) / total).toInt().coerceIn(0, 100)
        val progress = context.getString(
            R.string.qingjian_download_notification_progress,
            percent,
            Formatter.formatShortFileSize(context, downloaded),
            Formatter.formatShortFileSize(context, total),
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_keyboard_24)
            .setContentTitle(context.getString(R.string.qingjian_download_notification_title, model.title))
            .setContentText(progress)
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openSettings(context))
            .addAction(
                0,
                context.getString(R.string.qingjian_download_cancel),
                cancel(context, model.id),
            )
            .build()
    }

    fun completed(context: Context, model: QingjianModel): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_keyboard_24)
            .setContentTitle(context.getString(R.string.qingjian_download_notification_title, model.title))
            .setContentText(context.getString(R.string.qingjian_download_notification_completed))
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openSettings(context))
            .build()

    fun failed(context: Context, model: QingjianModel, error: String?): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_keyboard_24)
            .setContentTitle(context.getString(R.string.qingjian_download_notification_title, model.title))
            .setContentText(
                context.getString(
                    R.string.qingjian_download_notification_failed,
                    error?.takeIf { it.isNotBlank() } ?: context.getString(R.string.qingjian_download_unknown_error),
                )
            )
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openSettings(context))
            .build()

    fun openSettings(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_RUN
            putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.Qingjian)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            2001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun cancel(context: Context, modelId: String): PendingIntent {
        val intent = Intent(context, QingjianDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_MODEL_ID, modelId)
        }
        return PendingIntent.getService(
            context,
            2002,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun notify(context: Context, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Android 13+ users may deny notification permission; the foreground download still runs.
        }
    }

    fun cancelNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
