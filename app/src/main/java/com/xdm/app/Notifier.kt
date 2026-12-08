package com.xdm.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.xdm.app.engine.FileTypes
import java.util.Locale

/** Every notification Comet shows: the ongoing download one, and one per finished file. */
object Notifier {
    const val CHANNEL_PROGRESS = "comet_progress"
    const val CHANNEL_DONE = "comet_done"
    const val ACTION_PAUSE_ALL = "com.xdm.app.PAUSE_ALL"
    const val ACTION_MODEL = "com.xdm.app.MODEL"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Downloads in progress", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** The ongoing notification: how many files, percent, speed and time left. */
    fun progress(ctx: Context, items: List<DownloadHub.Item>): Notification {
        val running = items.filter { it.state == DownloadHub.State.RUNNING }
        val queued = items.count { it.state == DownloadHub.State.QUEUED }
        val done = running.sumOf { it.done }
        val total = running.sumOf { it.total }
        val speed = running.sumOf { it.speed }
        val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
        val title = when {
            running.isEmpty() -> "Comet downloads"
            running.size == 1 -> running[0].name
            else -> "${running.size} downloads"
        }
        val eta = if (speed > 0 && total > done) formatEta((total - done) / speed) else ""
        val line = buildList {
            if (total > 0) add("$pct%")
            if (speed > 0) add(formatSize(speed) + "/s")
            if (eta.isNotEmpty()) add(eta)
            if (queued > 0) add("$queued waiting")
        }.joinToString(" · ").ifEmpty { "Starting…" }

        val pause = PendingIntent.getService(
            ctx, 1, Intent(ctx, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(ctx, CHANNEL_PROGRESS)
            .setContentTitle(title)
            .setContentText(line)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, pct, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, "Pause all", pause)
            .build()
    }

    /** Ongoing notification while the on-phone AI model downloads. */
    fun model(ctx: Context): Notification {
        val p = com.xdm.app.ai.LocalAi.progress
        return NotificationCompat.Builder(ctx, CHANNEL_PROGRESS)
            .setContentTitle("Comet AI model")
            .setContentText(com.xdm.app.ai.LocalAi.note.ifBlank { "Working\u2026" })
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, if (p >= 0) (p * 100).toInt() else 0, p < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
            .build()
    }

    /** Shown when a file finishes, so you notice it even when you are in another app. */
    fun finished(ctx: Context, item: DownloadHub.Item) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val open: PendingIntent = if (item.savedUri != null) {
            val mime = FileTypes.mimeFromExt(FileTypes.extOf(item.name)) ?: "*/*"
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(item.savedUri), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(
                ctx, item.id.hashCode(), view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            openApp(ctx)
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL_DONE)
            .setContentTitle(item.name)
            .setContentText("Saved to " + Storage.WHERE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            nm.notify(10_000 + (item.id.hashCode() and 0xFFFF), n)
        } catch (_: SecurityException) {
            // Notifications turned off for Comet. The download itself is unaffected.
        }
    }

    fun formatSize(b: Long): String {
        if (b <= 0) return "0 B"
        val u = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = b.toDouble()
        var i = 0
        while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
        return String.format(Locale.US, "%.1f %s", v, u[i])
    }

    /** "45 s left", "3 min left", "1 h 5 min left". */
    fun formatEta(seconds: Long): String {
        val s = seconds.coerceAtLeast(1)
        return when {
            s < 60 -> "$s s left"
            s < 3600 -> "${(s + 30) / 60} min left"
            s < 86_400 -> "${s / 3600} h ${(s % 3600) / 60} min left"
            else -> "over a day left"
        }
    }
}
