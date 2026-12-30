package com.gomusicdl.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.ui.AppViewModel
import com.gomusicdl.android.ui.PendingDownload

@Composable
fun DownloadQualityDialog(request: PendingDownload, vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    var choice by rememberSaveable(request) { mutableStateOf(request.initialQuality) }
    val dismiss = { vm.finishDownloadSelection(request, null) }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = colors.surface,
        title = { PaceHeader("选择下载音质") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val song = request.songs.singleOrNull()
                Text(
                    text = if (song == null) "批量下载 ${request.songs.size} 首歌曲"
                    else listOf(song.name, song.artist).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("仅用于本次下载，实际音质以音源提供的版本为准。", style = MaterialTheme.typography.bodySmall)
                Column(Modifier.selectableGroup()) {
                    AudioQuality.userSelectable.forEach { quality ->
                        val selected = choice == quality
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                                .selectable(selected, role = Role.RadioButton) { choice = quality }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(quality.label, color = if (selected) colors.primary else colors.onSurface)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { vm.finishDownloadSelection(request, choice) }) { Text("开始下载") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
