package com.gomusicdl.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.gomusicdl.android.data.JamendoFavoritePlan
import com.gomusicdl.android.data.JamendoFavoritesSync
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.ui.AppViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Keep both credentials and the prepared client in this dialog's composition only.
@Composable
internal fun JamendoFavoritesDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var prepared by remember { mutableStateOf<Pair<JamendoFavoritesSync, JamendoFavoritePlan>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }

    fun preview() {
        if (busy || prepared != null || clientId.isBlank() || token.isBlank()) return
        busy = true
        error = ""
        scope.launch {
            try {
                val client = JamendoFavoritesSync(clientId.trim(), token.trim(), vm.repository)
                val plan = client.preview()
                prepared = client to plan
                clientId = ""
                token = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "预览失败，请检查网络、令牌和 music 权限后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun confirm(upload: Boolean) {
        if (busy) return
        val (client, plan) = prepared ?: return
        busy = true
        scope.launch {
            try {
                result = client.apply(plan, upload)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A request may already have completed remotely. Never retry an old plan.
                error = "操作未完成，部分收藏可能已更新。请重新输入凭据并预览。"
            } finally {
                prepared = null
                busy = false
            }
        }
    }

    val plan = prepared?.second
    val message = result
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !busy,
            dismissOnClickOutside = !busy,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        title = { Text("Jamendo 收藏同步") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    message != null -> Text(message)
                    plan == null -> {
                        Text("高级功能。需要你自己的 Jamendo 应用 client_id 和已授予 music 权限的 OAuth 访问令牌。单独的 client_id 无法访问个人收藏。")
                        Text("凭据仅用于本次操作，不保存到账号。预览只读取收藏。", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = clientId,
                            onValueChange = { clientId = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("client_id") },
                            enabled = !busy,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        )
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("OAuth access_token") },
                            enabled = !busy,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        )
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                    }
                    else -> {
                        Text("目标账号  ${plan.userName}", style = MaterialTheme.typography.titleMedium)
                        FavoritePreview("从 Jamendo 加入本机喜欢", plan.toImport)
                        FavoritePreview("从本机加入 Jamendo 收藏", plan.toUpload)
                        if (plan.toImport.isEmpty() && plan.toUpload.isEmpty()) {
                            Text("本次未发现需要补齐的 Jamendo 收藏。")
                        } else {
                            Text("只补齐缺少的收藏，不会删除任何歌曲。只拉取不会改动 Jamendo 账号。")
                            OutlinedButton(
                                onClick = { confirm(false) },
                                enabled = !busy && plan.toImport.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("只拉取 ${plan.toImport.size} 首到本机") }
                            Button(
                                onClick = { confirm(true) },
                                enabled = !busy && plan.toUpload.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("双向补齐并上传 ${plan.toUpload.size} 首") }
                        }
                    }
                }
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (plan == null) "正在读取收藏…" else "正在更新收藏…")
                }
            }
        },
        confirmButton = {
            if (plan == null && message == null) {
                Button(onClick = { preview() }, enabled = !busy && clientId.isNotBlank() && token.isNotBlank()) {
                    Text("只读预览")
                }
            } else {
                TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("关闭") }
            }
        },
        dismissButton = {
            if (plan != null) {
                TextButton(onClick = { if (!busy) prepared = null }, enabled = !busy) { Text("重新输入") }
            } else if (message == null) {
                TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
            }
        },
    )
}

@Composable
private fun FavoritePreview(label: String, songs: List<Song>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("$label · ${songs.size} 首", style = MaterialTheme.typography.titleSmall)
        songs.take(3).forEach { song ->
            Text(
                listOf(song.name, song.artist).filter { it.isNotBlank() }.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (songs.size > 3) Text("另有 ${songs.size - 3} 首", style = MaterialTheme.typography.bodySmall)
    }
}
