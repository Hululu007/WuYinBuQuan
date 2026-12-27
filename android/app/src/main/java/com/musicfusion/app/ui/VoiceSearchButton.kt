package com.musicfusion.app.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/** 语音输入话筒（原型 i-mic 线描）：rect 9,3,6x11 rx3 + 托弧 + 支杆，19dp。 */
@Composable
fun VoiceMicIcon(color: Color) {
    Canvas(modifier = Modifier.size(19.dp)
        .semantics { contentDescription = "语音输入" }) {
        val scale = size.width / 24f
        fun x(v: Float) = v * scale
        fun y(v: Float) = v * scale
        val stroke = Stroke(width = 1.8f * scale, cap = StrokeCap.Round)
        drawRoundRect(color = color,
            topLeft = Offset(x(9f), y(3f)),
            size = Size(x(6f), y(11f)),
            cornerRadius = CornerRadius(x(3f), x(3f)), style = stroke)
        val cradle = Path().apply {
            moveTo(x(5.5f), y(11f))
            arcTo(Rect(x(5.5f), y(4.5f), x(18.5f), y(17.5f)), 180f, -180f, false)
        }
        drawPath(cradle, color, style = stroke)
        drawLine(color, Offset(x(12f), y(17.5f)), Offset(x(12f), y(21f)),
            strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}

/**
 * fix177 各底部菜单页搜索框共用语音输入按钮：调系统语音识别，
 * 识别文字回调 [onResult]（填入搜索框并触发搜索由调用方完成）；
 * 取消/失败不回调，不清空已有输入。图标绿色与「搜索」文字同色，
 * TextButton 触控区 ≥48dp。
 */
@Composable
fun VoiceSearchButton(
    prompt: String = "说出要搜索的内容",
    onResult: (String) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!text.isNullOrBlank()) onResult(text)
        }
    }
    TextButton(onClick = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        runCatching { voiceLauncher.launch(intent) }
    }) { VoiceMicIcon(color = tokens.primary) }
}
