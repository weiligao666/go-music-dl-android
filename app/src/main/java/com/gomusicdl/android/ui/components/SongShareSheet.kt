package com.gomusicdl.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongShareSheet(song: Song, onDismiss: () -> Unit) = key(song) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val info = remember(song) { SongShareInfo.from(song) }
    var poster by remember { mutableStateOf<Bitmap?>(null) }
    var posterFailed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf<SongShareTarget?>(null) }
    var imageUri by remember { mutableStateOf<Uri?>(null) }

    fun notifyUser(message: String) = Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
    LaunchedEffect(song) {
        try {
            poster = SongSharing.render(app, info, song.cover)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            posterFailed = true
        }
    }

    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notifyUser("操作失败，请检查可用空间或改用其他分享方式")
            } finally {
                busy = false
            }
        }
    }

    fun send(target: SongShareTarget?, withImage: Boolean) = perform {
        val uri = if (withImage) imageUri ?: SongSharing.temporaryImage(app, checkNotNull(poster))
            .also { imageUri = it } else null
        if (!SongSharing.launch(context, info, uri, target)) {
            if (target != null) unavailable = target else notifyUser("没有可接收的应用")
        }
    }

    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bitmap = poster
        if (uri != null && bitmap != null) perform {
            SongSharing.saveToDocument(app, bitmap, uri)
            notifyUser("已保存海报")
        }
    }
    fun savePoster() = perform {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SongSharing.saveToGallery(app, checkNotNull(poster))
            notifyUser("已保存到相册的 GoMusic 文件夹")
        } else {
            saveDocument.launch("GoMusic-" + System.currentTimeMillis() + ".png")
        }
    }

    val imageReady = poster != null && !busy
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("分享音乐", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭分享") }
            }
            Box(
                Modifier.width(172.dp).aspectRatio(0.8f)
                    .clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = poster
                when {
                    bitmap != null -> Image(
                        bitmap.asImageBitmap(), info.title + " · " + info.artist + "，查看大图",
                        Modifier.fillMaxSize().clickable(role = Role.Button) { preview = true },
                    )
                    posterFailed -> Text("海报生成失败", color = colors.error)
                    else -> CircularProgressIndicator()
                }
            }
            Text(
                when {
                    posterFailed -> info.text.substringBefore('\n')
                    info.url != null -> "好友收到歌曲链接，动态使用扫码海报"
                    else -> "这首歌没有公开链接，分享海报不包含音频文件"
                },
                color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth()) {
                SongShareTarget.entries.forEach { target ->
                    val (icon, tint) = when (target) {
                        SongShareTarget.WECHAT -> Icons.Default.ChatBubble to Color(0xFF008952)
                        SongShareTarget.QQ -> Icons.Default.Forum to Color(0xFF1573D3)
                        SongShareTarget.MOMENTS -> Icons.Default.Camera to Color(0xFF7951BD)
                        SongShareTarget.QZONE -> Icons.Default.Star to Color(0xFFC86607)
                    }
                    val useImage = target.needsImage(info)
                    ShareAction(target.label, icon, if (useImage) imageReady else !busy, tint) {
                        send(target, useImage)
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth()) {
                val copyLabel = if (info.url == null) "复制歌名" else "复制链接"
                ShareAction(copyLabel, Icons.Default.ContentCopy, !busy) {
                    perform {
                        val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                        clipboard.setPrimaryClip(ClipData.newPlainText("音乐分享", info.url ?: info.title))
                        if (Build.VERSION.SDK_INT < 33) notifyUser(if (info.url == null) "已复制歌名" else "已复制链接")
                    }
                }
                ShareAction("保存海报", Icons.Default.SaveAlt, imageReady) { savePoster() }
                ShareAction("分享海报", Icons.Default.Image, imageReady) { send(null, true) }
                ShareAction(if (info.url == null) "分享文字" else "更多应用", Icons.Default.MoreHoriz, !busy) {
                    send(null, false)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (preview) poster?.let { bitmap ->
        Dialog(onDismissRequest = { preview = false }) {
            Image(bitmap.asImageBitmap(), "音乐海报，点击关闭", Modifier.fillMaxWidth().clickable { preview = false })
        }
    }
    unavailable?.let { target ->
        val image = target.needsImage(info)
        val display = if (target == SongShareTarget.QZONE) "QQ 空间动态" else target.label
        AlertDialog(
            onDismissRequest = { unavailable = null },
            title = { Text("未找到“$display”分享入口") },
            text = {
                Text(if (target.feed) "应用未安装或当前版本未开放此入口。可保存海报，打开$display，选择相册里的图片发布。"
                else "应用未安装或当前版本未开放此入口。可在系统分享面板中选择其他应用。")
            },
            confirmButton = {
                TextButton(onClick = {
                    unavailable = null
                    if (target.feed) savePoster() else send(null, image)
                }) { Text(if (target.feed) "保存海报" else "系统分享") }
            },
            dismissButton = { TextButton(onClick = { unavailable = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun RowScope.ShareAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    background: Color? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.38f
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(46.dp).background((background ?: colors.surfaceContainerHighest).copy(alpha = alpha), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (background == null) colors.onSurfaceVariant.copy(alpha = alpha) else Color.White)
        }
        Text(label, color = colors.onSurface.copy(alpha = alpha), style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center)
    }
}
