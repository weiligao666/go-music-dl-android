package com.gomusicdl.android.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.MainActivity
import com.gomusicdl.android.R
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service keeping batch/Hi-Res downloads alive when the app is backgrounded or screen-off,
 * displaying real-time progress notifications with one-tap cancel control.
 */
class DownloadForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotifyMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) {
            GoMusicApp.instance.downloadManager.cancelAllActive()
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initial = buildNotification(GoMusicApp.instance.downloadManager.tasks.value)
        startForegroundCompat(initial)

        if (observerJob == null) {
            observerJob = scope.launch {
                GoMusicApp.instance.downloadManager.tasks.collectLatest { tasks ->
                    val fgTasks = tasks.filter { it.status.requiresForegroundService }
                    if (fgTasks.isEmpty()) {
                        stopSelfCleanly()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastNotifyMs >= 250L) {
                            lastNotifyMs = now
                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            nm.notify(NOTIFICATION_ID, buildNotification(tasks))
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun stopSelfCleanly() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "音乐下载进度",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "后台批量下载与封面标签写入进度通知"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(tasks: List<DownloadTask>): Notification {
        val active = tasks.filter { it.status.requiresForegroundService }
        val current = active.firstOrNull {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.TAGGING || it.status == DownloadStatus.DECRYPTING
        } ?: active.firstOrNull()

        val title = if (active.size <= 1 && current != null) {
            "${current.status.label}：${current.song.name}"
        } else {
            "正在下载音乐（${active.size} 项进行中）"
        }

        val percent = ((current?.progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
        val contentText = when {
            current == null -> "准备下载..."
            active.size > 1 -> "${current.song.name} · ${current.status.label} ($percent%)"
            else -> "${current.song.artist.ifBlank { "未知歌手" }} · ${current.message}"
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPending = PendingIntent.getService(
            this,
            102,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val indeterminate = current == null ||
            current.status == DownloadStatus.QUEUED ||
            current.status == DownloadStatus.RESOLVING

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent, indeterminate)
            .setContentIntent(openPending)
            .addAction(0, "全部取消", cancelPending)
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "go_music_dl_downloads"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_CANCEL_ALL = "com.gomusicdl.android.ACTION_CANCEL_ALL_DOWNLOADS"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, DownloadForegroundService::class.java)
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }
    }
}
