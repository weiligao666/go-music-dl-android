package com.gomusicdl.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.player.PlaybackUiState
import com.gomusicdl.android.ui.AppViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SongDetailsSheet(song: Song, playback: PlaybackUiState, vm: AppViewModel) {
    val source = MusicSource.fromId(song.source)
    val current = playback.currentSong?.uniqueKey == song.uniqueKey
    val actual = playback.actualSong.takeIf { current }
    val preview = current && playback.resolvedStream?.isPreview == true
    ModalBottomSheet(onDismissRequest = vm::closeSongDetails) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CoverArt(song.cover, Modifier.size(76.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.name, style = MaterialTheme.typography.titleLarge)
                    Text(song.artist.ifBlank { "未知歌手" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    vm.closeSongDetails()
                    if (!current) vm.playerController.playSong(song)
                    vm.setShowNowPlaying(true)
                }) { Text(if (current) "查看播放页" else "播放") }
                FilledTonalButton(onClick = { vm.openSongShare(song) }) { Text("分享音乐") }
                if (source != MusicSource.PODCAST) {
                    FilledTonalButton(onClick = { vm.openSwitchSource(song) }) { Text("换源") }
                }
                if (song.isLocal && source == MusicSource.LOCAL && song.extra["display_name"] != null) {
                    SaveAudioCopyButton(song, vm)
                } else if (!song.isLocal) {
                    TextButton(onClick = { vm.downloadSong(song) }) { Text("下载") }
                }
                if (!song.isLocal && source?.supportsAlbum == true && song.albumId.isNotBlank() && song.albumId != "0") {
                    TextButton(onClick = {
                        vm.closeSongDetails()
                        vm.setShowNowPlaying(false)
                        val id = if (source == MusicSource.JOOX && '|' !in song.albumId) "hk|${song.albumId}" else song.albumId
                        vm.openPlaylistOrAlbum(Playlist(id, song.album.ifBlank { "专辑" },
                            cover = song.cover, source = song.source, isAlbum = true))
                    }) { Text(if (source == MusicSource.BILIBILI) "查看合集" else "查看专辑") }
                }
            }
            HorizontalDivider()
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailField("来源", source?.displayName ?: song.source)
                    if (song.extra["partial_search"] == "true") DetailField("搜索范围", "索引暂不可用，结果来自公开歌单中匹配的曲目。")
                    DetailField("专辑", song.album)
                    DetailField("时长", song.formatDuration())
                    DetailField("格式", listOfNotNull(
                        song.ext.uppercase().takeIf { it.isNotBlank() },
                        song.bitrate.takeIf { it > 0 }?.let { "$it kbps" },
                        song.formatSize().takeIf { it.isNotBlank() },
                    ).joinToString(" · "))
                    if (song.isLocal) {
                        DetailField("文件名", song.extra["display_name"].orEmpty())
                        DetailField("位置", song.extra["relative_path"].orEmpty().ifBlank { song.extra["file_path"].orEmpty() })
                        if (song.extra["display_name"] == null) DetailField("另存副本", "请在本地曲库扫描并打开此文件。")
                    }
                    if (current && playback.isPlayingOfflineLocal) {
                        DetailField("实际音源", "本地音频")
                    } else if (actual != null && actual.uniqueKey != song.uniqueKey) {
                        DetailField("实际音源", "${actual.sourceEnum().displayName} · ${actual.name} · ${actual.artist}")
                    }
                    if (preview) DetailField("当前播放", "试听片段")
                    if (source == MusicSource.APPLE) DetailField("播放说明", "应用内提供试听。")
                }
            }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.width(84.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f))
    }
}
