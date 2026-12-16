package com.musicfusion.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 二维码展示（静态代码，未编译验证；zxing core 占位依赖见
 * app/build.gradle.kts，CI 首跑校准 API）：MultiFormatWriter
 * 生成 Bitmap 后 Compose Image 展示。生成失败（内容过长/
 * 编码异常）回落只显示 URL 文本，客人仍可手动输入地址。
 * 二维码固定黑白配色不读主题令牌——扫码识别需要高对比，
 * 深色舞台主题下反色码多数扫码器不认。
 */
@Composable
fun QrCodeImage(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 180.dp,
) {
    val tokens = LocalMusicFusionTokens.current
    val bitmap = remember(content) {
        runCatching { encodeQrBitmap(content, QR_BITMAP_SIZE_PX) }
            .getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "扫码点歌二维码",
            modifier = modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    } else {
        Text(
            content,
            fontSize = tokens.bodySize,
            color = tokens.onSurface,
            modifier = modifier,
        )
    }
}

private const val QR_BITMAP_SIZE_PX = 512

/** QR 编码为黑白 Bitmap（UTF-8，静区 margin=1 模块）。 */
private fun encodeQrBitmap(content: String, sizePx: Int): Bitmap {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val matrix = MultiFormatWriter().encode(
        content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints,
    )
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        for (x in 0 until matrix.width) {
            pixels[y * matrix.width + x] =
                if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    return Bitmap.createBitmap(
        pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888,
    )
}
