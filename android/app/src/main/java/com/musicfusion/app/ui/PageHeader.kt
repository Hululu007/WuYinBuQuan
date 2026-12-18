package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.sync.NasConnectionState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 六页统一页眉（fix37 原型定版）：问候 + NAS 三态状态（可点跳
 * 设置曲库与存储配置）+ 页标题（保留各页特色）+ 搜索框。
 * 搜索范围随页面：发现聚合 / 我的搜曲库 / MV 搜 MV /
 * K歌搜歌点歌 / 电台搜电台 / 设置搜设置项。
 * [searchPlaceholder] 为空时不渲染搜索框（发现页搜索框带返回/
 * 清空两态，自行渲染，只共用问候+状态+标题部分）。
 */
@Composable
fun PageHeader(
    nasState: NasConnectionState,
    onNasStatusClick: () -> Unit,
    title: String,
    subtitle: String? = null,
    searchPlaceholder: String? = null,
    searchValue: String = "",
    onSearchValueChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    searchActionLabel: String = "搜索",
    /** 标题行右侧附加动作（如电台页「添加流地址」）。 */
    trailing: @Composable () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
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
            }
            trailing()
        }
        if (searchPlaceholder != null) {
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
                        TextButton(onClick = onSearch) {
                            Text(searchActionLabel)
                        }
                    }
                },
            )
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
