package com.musicfusion.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.sync.NasConnectionState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.dialogSurface

/**
 * 六页统一页眉（fix37 原型定版）：问候 + NAS 三态状态（可点跳
 * 设置曲库与存储配置）+ 页标题（保留各页特色）+ 搜索框。
 * 搜索范围随页面：发现聚合 / 我的搜曲库 / MV 搜 MV /
 * K歌搜歌点歌 / 电台搜电台 / 设置搜设置项。
 * [searchPlaceholder] 为空时不渲染搜索框（发现页搜索框带返回/
 * 清空两态，自行渲染，只共用问候+状态+标题部分）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageHeader(
    nasState: NasConnectionState,
    onNasStatusClick: () -> Unit,
    title: String,
    subtitle: String? = null,
    /** fix89 标题旁 ⓘ 说明（原型口径）：长简介收进点按底部弹层，
     *  页眉只留标题+ⓘ；与 subtitle 二选一。 */
    infoText: String? = null,
    includeSearch: Boolean = true,
    searchPlaceholder: String? = null,
    searchValue: String = "",
    onSearchValueChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    searchActionLabel: String = "搜索",
    /** 标题行右侧附加动作（如电台页「添加流地址」）。 */
    trailing: @Composable () -> Unit = {},
    /** fix153 标题前附加动作（如我的音乐我做主返回设置图标）。 */
    leading: @Composable () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    var showInfo by remember { mutableStateOf(false) }
    Column {
        GreetingNasRow(nasState, onNasStatusClick)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                leading()
                Text(
                    title, fontSize = (tokens.titleSize.value + 5).sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = tokens.onBackground,
                    modifier = Modifier.padding(
                        top = tokens.chipSpacing / 2,
                        bottom = tokens.itemSpacing,
                    ),
                )
                subtitle?.let {
                    Text(
                        "  $it", fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                if (infoText != null) {
                    // ⓘ 与发现页分区标题同几何（原型）：28dp 热区、
                    // captionSize 圆圈 1dp 描边、圈内 i 粗体 0.75 倍
                    Box(
                        modifier = Modifier.size(28.dp)
                            .clickable { showInfo = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier.padding(start = 4.dp)
                                .size(tokens.captionSize.value.dp)
                                .border(
                                    1.dp, tokens.onSurfaceMuted,
                                    CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "i",
                                fontSize = tokens.captionSize * 0.75f,
                                fontWeight = FontWeight.Bold,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                }
            }
            trailing()
        }
    if (includeSearch && searchPlaceholder != null) {
        PageSearchBar(
            searchPlaceholder = searchPlaceholder,
            searchValue = searchValue,
            onSearchValueChange = onSearchValueChange,
            onSearch = onSearch,
            searchActionLabel = searchActionLabel,
        )
    }
    }
    if (showInfo && infoText != null) {
        ModalBottomSheet(
            onDismissRequest = { showInfo = false },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true),
            containerColor = tokens.dialogSurface,
            contentColor = tokens.onSurface,
            shape = RoundedCornerShape(
                topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
            ) {
                Text(
                    title, fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onSurface,
                )
                Text(
                    infoText, fontSize = tokens.bodySize,
                    color = tokens.onSurfaceMuted,
                    modifier = Modifier.padding(top = tokens.itemSpacing),
                )
            }
        }
    }
}

/**
 * 问候 + NAS 三态状态行（fix46 抽出共用）：六页页眉与搜索
 * 全屏页顶部同款；三态（未配置灰/已连接绿/已断开红）均可点
 * 跳设置曲库与存储配置。
 */
@Composable
fun GreetingNasRow(
    nasState: NasConnectionState,
    onNasStatusClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val hour = remember {
        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    }
    val greeting = when {
        hour < 6 -> "夜深了"
        hour < 12 -> "早上好"
        hour < 18 -> "下午好"
        else -> "晚上好"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$greeting · ",
            fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
        )
        NasStatusRow(nasState, onNasStatusClick)

    }
}
/**
 * fix260 页面搜索栏（与页眉拆开）：页眉固定不滚时，
 * 搜索栏放进滚动区首项与分类行/内容整页滚。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageSearchBar(
    searchPlaceholder: String,
    searchValue: String = "",
    onSearchValueChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    searchActionLabel: String = "搜索",
) {
    val tokens = LocalMusicFusionTokens.current
        OutlinedTextField(
            value = searchValue,
            onValueChange = onSearchValueChange,
            placeholder = { Text(searchPlaceholder) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (searchValue.isNotEmpty()) {
                        TextButton(onClick = { onSearchValueChange("") }) {
                            Text(
                                "×", fontSize = 20.sp,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                    // fix177 各底部菜单页搜索框统一语音输入：
                    // 识别文字填入并触发本页搜索，取消不清空
                    VoiceSearchButton(prompt = searchPlaceholder) { text ->
                        onSearchValueChange(text)
                        onSearch()
                    }
                    TextButton(onClick = onSearch) {
                        Text(searchActionLabel)
                    }
                }
            },
        )
}
