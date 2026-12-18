package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.delay

/**
 * 听歌识曲界面（fix38 入口接骨架）：聆听波形 → 识别中 → 结果卡。
 * 识曲引擎为服务端骨架（AcoustID/命令引擎，未配置不造假）：
 * 未配置时结果卡明示未配置与配置路径，不伪造识别结果。
 */
private enum class RecognitionPhase { IDLE, LISTENING, RECOGNIZING, RESULT }

@Composable
fun RecognitionScreen(onBack: () -> Unit) {
    val tokens = LocalMusicFusionTokens.current
    var phase by remember { mutableStateOf(RecognitionPhase.IDLE) }
    LaunchedEffect(phase) {
        when (phase) {
            RecognitionPhase.LISTENING -> {
                delay(3000)
                phase = RecognitionPhase.RECOGNIZING
            }
            RecognitionPhase.RECOGNIZING -> {
                delay(1500)
                phase = RecognitionPhase.RESULT
            }
            else -> Unit
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("‹ 返回", fontSize = tokens.bodySize)
            }
            Text(
                "听歌识曲", fontSize = tokens.titleSize,
                fontWeight = FontWeight.ExtraBold, color = tokens.onBackground,
            )
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(tokens.cardRadius),
            colors = CardDefaults.cardColors(
                containerColor = tokens.card, contentColor = tokens.onSurface,
            ),
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 聆听波形：五根竖条，聆听/识别中高亮，静止时弱化
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(72.dp),
                ) {
                    listOf(24, 48, 64, 40, 28).forEach { h ->
                        Box(
                            modifier = Modifier.width(8.dp).height(h.dp)
                                .background(
                                    if (phase == RecognitionPhase.LISTENING ||
                                        phase == RecognitionPhase.RECOGNIZING
                                    ) tokens.primary else tokens.onSurfaceMuted,
                                    RoundedCornerShape(4.dp),
                                ),
                        )
                    }
                }
                Text(
                    when (phase) {
                        RecognitionPhase.IDLE -> "把手机靠近正在播放的音乐，点「开始识别」"
                        RecognitionPhase.LISTENING -> "正在聆听…"
                        RecognitionPhase.RECOGNIZING -> "识别中…"
                        RecognitionPhase.RESULT -> "识别结果"
                    },
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
                if (phase == RecognitionPhase.IDLE ||
                    phase == RecognitionPhase.RESULT
                ) {
                    TextButton(
                        onClick = { phase = RecognitionPhase.LISTENING },
                    ) {
                        Text(
                            if (phase == RecognitionPhase.RESULT) "再识别一次"
                            else "开始识别",
                        )
                    }
                }
            }
        }
        if (phase == RecognitionPhase.RESULT) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(tokens.cardRadius),
                colors = CardDefaults.cardColors(
                    containerColor = tokens.card,
                    contentColor = tokens.onSurface,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "识曲服务未配置",
                        fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "当前未配置识曲引擎（服务端 AcoustID/命令引擎骨架），" +
                            "无法给出识别结果，不会伪造歌名。配置服务端识曲后，" +
                            "这里会显示识别到的歌曲并可直接播放/收藏。",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
    }
}
