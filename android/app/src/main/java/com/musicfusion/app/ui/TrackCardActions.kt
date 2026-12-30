package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.musicfusion.app.R
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * fix170 图标点按功能说明提示：歌曲卡图标去文字后，点按
 * 弹出通俗说明（深底白字，与 TransientNotice 同套样式），
 * 显示满 3 秒淡出；连点换文案并以 nonce 重计时。全局单
 * 浮层由 AppNav 根 Box 挂载 [IconActionTipHost]，各列表
 * 共用不各自占位、不挤卡片布局。
 */
object IconActionTip {
    val state = MutableStateFlow<Pair<String, Long>?>(null)
    private var nonce = 0L

    fun show(text: String) {
        nonce++
        state.value = text to nonce
    }
}

/** fix170 说明提示浮层宿主：顶部居中，不挡底部菜单/迷你条。 */
@Composable
fun IconActionTipHost() {
    val tip by IconActionTip.state.collectAsState()
    val current = tip ?: return
    Box(
        modifier = Modifier.fillMaxSize()
            .padding(top = 72.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        // key=nonce：同文案连点也重播 3 秒计时
        androidx.compose.runtime.key(current.second) {
            TransientNotice(current.first)
        }
    }
}

/**
 * fix152 歌曲卡片直达图标行：添加到播放列表 / 添加到歌单 /
 * 收藏 / 下载，图标去文字直接放在每首歌曲卡片上，不再藏进
 * 「更多」下拉菜单多一层操作。fix170：爱心实心=已收藏、
 * 空心=未收藏，点按切换（再点取消）；每个图标点按弹 3 秒
 * 功能说明提示（文案与动作结果一致），不常驻文字标签。
 * 下载需选去向（本地/NAS/MV）时由调用方经 [downloadMenu]
 * 在下载图标处锚定目标菜单，其余三项点按即生效。
 */
@Composable
fun TrackCardIconActions(
    onEnqueue: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    /** fix170 收藏态：true 实心爱心，false 空心。 */
    isFavorite: Boolean = false,
    downloadMenu: @Composable () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    Row {
        onEnqueue?.let {
            IconButton(
                onClick = {
                    IconActionTip.show("已添加到播放列表")
                    it()
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_player_queue),
                    contentDescription = "添加到播放列表",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onAddToPlaylist?.let {
            IconButton(
                onClick = {
                    IconActionTip.show("添加到歌单")
                    it()
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_track_add_playlist),
                    contentDescription = "添加到歌单",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onFavorite?.let {
            IconButton(
                onClick = {
                    IconActionTip.show(
                        if (isFavorite) "已取消收藏"
                        else "已收藏",
                    )
                    it()
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    painterResource(
                        if (isFavorite)
                            R.drawable.ic_player_favorite_filled
                        else R.drawable.ic_player_favorite,
                    ),
                    contentDescription =
                        if (isFavorite) "取消收藏" else "添加到收藏",
                    tint = tokens.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onDownload?.let {
            Box {
                IconButton(
                    onClick = {
                        IconActionTip.show("下载")
                        it()
                    },
                    modifier = Modifier.size(40.dp),
                ) {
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
 * 无 MV 音源时 MV 置灰标「MV（无）」。fix170 点按同样弹
 * 3 秒说明提示，下拉内菜单项文字保留。
 */
@Composable
fun TrackMoreMenu(
    hasMv: Boolean = true,
    onPlayMv: (() -> Unit)? = null,
    onKaraoke: (() -> Unit)? = null,
    onPerform: (() -> Unit)? = null,
    /** fix170 删除：仅 NAS/本地/下载自有文件卡传入，在线卡不显示。 */
    onDelete: (() -> Unit)? = null,
    /** fix254 删除项明示口径（删文件/移除记录），不笼统「删除」。 */
    deleteLabel: String = "删除",
) {
    val tokens = LocalMusicFusionTokens.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = {
                IconActionTip.show(
                    if (onDelete != null && onPlayMv == null) "更多"
                    else "更多：MV / K歌 / 演奏")
                expanded = true
            },
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_track_more),
                contentDescription = "更多",
                tint = tokens.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            onPlayMv?.let { playMv ->
                DropdownMenuItem(
                    text = { Text(if (hasMv) "MV" else "MV（无）") },
                    enabled = hasMv,
                    onClick = { expanded = false; playMv() },
                )
            }
            onKaraoke?.let { karaoke ->
                DropdownMenuItem(
                    text = { Text("K歌") },
                    onClick = { expanded = false; karaoke() },
                )
            }
            onPerform?.let { perform ->
                DropdownMenuItem(
                    text = { Text("演奏") },
                    onClick = { expanded = false; perform() },
                )
            }
            // fix170 删除是下拉菜单文字项（图标本身无常驻文字）
            onDelete?.let { delete ->
                DropdownMenuItem(
                    text = {
                        Text(deleteLabel, color =
                            androidx.compose.ui.graphics.Color(0xFFFF6B6B))
                    },
                    onClick = { expanded = false; delete() },
                )
            }
        }
    }
}
