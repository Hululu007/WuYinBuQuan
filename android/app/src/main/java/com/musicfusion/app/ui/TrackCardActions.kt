package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.musicfusion.app.R
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * fix152 歌曲卡片直达图标行：添加到播放列表 / 添加到歌单 /
 * 添加到收藏 / 下载，图标去文字直接放在每首歌曲卡片上，
 * 不再藏进「更多」下拉菜单多一层操作。下载需选去向
 * （本地/NAS/MV）时由调用方经 [downloadMenu] 在下载图标处
 * 锚定目标菜单，其余三项点按即生效。
 */
@Composable
fun TrackCardIconActions(
    onEnqueue: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    downloadMenu: @Composable () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    Row {
        onEnqueue?.let {
            IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_player_queue),
                    contentDescription = "添加到播放列表",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onAddToPlaylist?.let {
            IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_track_add_playlist),
                    contentDescription = "添加到歌单",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onFavorite?.let {
            IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_player_favorite),
                    contentDescription = "添加到收藏",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onDownload?.let {
            Box {
                IconButton(onClick = it, modifier = Modifier.size(40.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_player_download),
                        contentDescription = "下载",
                        tint = tokens.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                downloadMenu()
            }
        }
    }
}

/**
 * fix163 歌曲卡片「更多」竖三点下拉：MV/K歌/演奏收进下拉，
 * 与推荐歌单/榜单详情同口径。点卡片本身播放，下拉不重复播放项；
 * 无 MV 音源时 MV 置灰标「MV（无）」。
 */
@Composable
fun TrackMoreMenu(
    hasMv: Boolean = true,
    onPlayMv: () -> Unit,
    onKaraoke: () -> Unit,
    onPerform: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(40.dp)) {
            Icon(
                painterResource(R.drawable.ic_track_more),
                contentDescription = "更多",
                tint = tokens.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(if (hasMv) "MV" else "MV（无）") },
                enabled = hasMv,
                onClick = { expanded = false; onPlayMv() },
            )
            DropdownMenuItem(
                text = { Text("K歌") },
                onClick = { expanded = false; onKaraoke() },
            )
            DropdownMenuItem(
                text = { Text("演奏") },
                onClick = { expanded = false; onPerform() },
            )
        }
    }
}
