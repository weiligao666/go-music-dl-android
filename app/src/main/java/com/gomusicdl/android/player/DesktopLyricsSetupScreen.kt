package com.gomusicdl.android.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DesktopLyricsSetupScreen(
    overlayAllowed: Boolean,
    notificationsAllowed: Boolean,
    triedOverlaySettings: Boolean,
    activationFailed: Boolean,
    appDisplayName: String = "Go Music",
    onOverlaySettings: () -> Unit,
    onAppSettings: () -> Unit,
    onNotifications: () -> Unit,
    onClose: () -> Unit,
) {
    val systemAppLookupName = if (appDisplayName == "Go Music") "Go Music" else "Go Music（系统应用列表保持默认名）"
    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Default.Lyrics, null, tint = MaterialTheme.colorScheme.primary)
            Text("桌面歌词权限", style = MaterialTheme.typography.headlineMedium)
            Text("让歌词在桌面或其他应用上方显示。设置一次后，下拉通知栏点媒体卡片上的「词」即可控制。",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("悬浮窗 · ${if (overlayAllowed) "已允许" else "必需 · 未允许"}", style = MaterialTheme.typography.titleMedium)
                    if (!overlayAllowed) {
                        Text("打开系统设置，找到 $systemAppLookupName，打开「允许显示在其他应用上层」或「显示悬浮窗」，然后返回。")
                        Button(onClick = onOverlaySettings, modifier = Modifier.fillMaxWidth()) { Text("去开启悬浮窗") }
                        if (triedOverlaySettings) Text("尚未检测到权限。若系统只显示应用列表，请点进 Go Music 再打开开关。")
                        Text("小米 / 澎湃 OS：若列表里没找到，尝试在应用信息或系统设置中搜索「悬浮窗」，或在「其他权限」中查找「显示悬浮窗」。部分版本菜单名称不同。",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onAppSettings, modifier = Modifier.fillMaxWidth()) { Text("找不到入口？打开应用信息") }
                    } else {
                        Text(if (activationFailed) "系统已授予权限，但悬浮窗未启动。请返回 $appDisplayName 重试。" else "悬浮窗权限已就绪，可使用媒体卡片上的「词」。")
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("应用通知 · ${if (notificationsAllowed) "已允许" else "可选 · 未允许"}", style = MaterialTheme.typography.titleMedium)
                    Text("用于下载进度和权限提醒。不授权也可以显示桌面歌词；媒体卡片由系统管理。", style = MaterialTheme.typography.bodyMedium)
                    if (!notificationsAllowed) {
                        OutlinedButton(onClick = onNotifications, modifier = Modifier.fillMaxWidth()) { Text("开启应用通知（可选）") }
                    }
                }
            }
            TextButton(onClick = onClose) { Text("返回") }
        }
    }
}
