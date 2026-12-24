package com.gomusicdl.android.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.R
import com.gomusicdl.android.ui.theme.GoMusicSystemBars
import com.gomusicdl.android.ui.theme.GoMusicTheme

/** Shared permission guide for the app settings and the media card. */
class DesktopLyricsPermissionActivity : ComponentActivity() {
    private var overlayAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private var triedOverlaySettings by mutableStateOf(false)
    private var activationFailed by mutableStateOf(false)
    private var enableOnGrant = false
    private val packageUri get() = Uri.fromParts("package", packageName, null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableOnGrant = savedInstanceState?.getBoolean(STATE_ENABLE) ?: intent.getBooleanExtra(EXTRA_ENABLE, false)
        triedOverlaySettings = savedInstanceState?.getBoolean(STATE_TRIED) == true
        cancelPrompt(this)
        setContent {
            val settings by (application as GoMusicApp).repository.settings.collectAsState()
            GoMusicTheme(themeMode = settings.themeMode) {
                GoMusicSystemBars(window)
                DesktopLyricsSetupScreen(
                    overlayAllowed = overlayAllowed,
                    notificationsAllowed = notificationsAllowed,
                    triedOverlaySettings = triedOverlaySettings,
                    activationFailed = activationFailed,
                    appDisplayName = settings.effectiveAppName,
                    onOverlaySettings = {
                        enableOnGrant = true
                        triedOverlaySettings = true
                        openSettings(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri),
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                            appSettings(),
                        )
                    },
                    onAppSettings = {
                        enableOnGrant = true
                        triedOverlaySettings = true
                        openSettings(appSettings(), Intent(Settings.ACTION_SETTINGS))
                    },
                    onNotifications = {
                        openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName), appSettings())
                    },
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayAllowed = Settings.canDrawOverlays(this)
        notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (enableOnGrant && overlayAllowed) {
            enableOnGrant = false
            if (!DesktopLyricsService.setEnabled(this, enabled = true, showControls = true)) {
                activationFailed = true
                return
            }
            lifecycleScope.launch {
                val state = withTimeoutOrNull(3_000L) {
                    DesktopLyricsService.overlayState.first { it != LyricsOverlayState.STARTING }
                }
                if (state == LyricsOverlayState.ATTACHED) {
                    Toast.makeText(this@DesktopLyricsPermissionActivity, "桌面歌词已开启，切出软件后自动显示", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    activationFailed = true
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_ENABLE, enableOnGrant)
        outState.putBoolean(STATE_TRIED, triedOverlaySettings)
        super.onSaveInstanceState(outState)
    }

    private fun appSettings() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)

    private fun openSettings(vararg destinations: Intent) {
        for (destination in destinations) {
            if (runCatching { startActivity(destination) }.isSuccess) return
        }
        Toast.makeText(this, R.string.media_lyrics_permission_manually, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val CHANNEL_ID = "go_music_dl_lyrics_setup"
        private const val NOTIFICATION_ID = 4110
        private const val EXTRA_ENABLE = "enable_lyrics_on_grant"
        private const val STATE_ENABLE = "enable_on_grant"
        private const val STATE_TRIED = "tried_overlay_settings"
        internal const val EXTRA_FROM_MEDIA_CARD = "com.gomusicdl.android.extra.FROM_MEDIA_CARD"
        internal var cardPermissionRequested = false

        fun intent(context: Context, enableOnGrant: Boolean = false): Intent =
            Intent(context, DesktopLyricsPermissionActivity::class.java).putExtra(EXTRA_ENABLE, enableOnGrant)

        fun pendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            intent(context, enableOnGrant = true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun notifyPermissionRequired(context: Context, intent: PendingIntent): Boolean = runCatching {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, context.getString(R.string.media_lyrics_on), NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setShowBadge(false) })
            if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return false
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(context.getString(R.string.media_lyrics_permission_title))
                .setContentText(context.getString(R.string.media_lyrics_permission_hint))
                .setContentIntent(intent)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000L)
                .setSilent(true)
                .build())
        }.isSuccess

        fun cancelPrompt(context: Context) {
            cardPermissionRequested = false
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }
}
