package com.musicfusion.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder

/**
 * 封面图加载与取色真接线（静态代码未编译，Coil/Palette API CI 首跑校准）。
 *
 * 封面来源优先级（[resolveCover]）：
 * 1. track.coverUrl 为 http(s)：在线插件 pic / 已同步的外部封面 URL，直用；
 * 2. coverUrl 为相对路径且已连接服务端：拼服务端地址（NAS 封面文件）；
 * 3. NAS 来源且已连接：服务端 GET /api/cover/:recordingId（带 Bearer token）；
 * 4. 本地文件来源：locator 文件路径，取色走内嵌封面
 *    （MediaMetadataRetriever.embeddedPicture），图片展示同路径解码；
 * 5. 都没有：占位块（歌名首字），取色返回 null 走令牌渐变。
 */
data class CoverSource(
    /** Coil model：URL 字符串或本地音频 File（内嵌封面在取色/展示层特判）。 */
    val model: Any?,
    val headers: Map<String, String> = emptyMap(),
    val isLocalAudioFile: Boolean = false,
)

fun resolveCover(
    track: MergedTrackUi?,
    badge: SourceBadgeUi?,
    serverUrl: String?,
    token: String?,
): CoverSource {
    if (track == null) return CoverSource(null)
    val auth = token?.takeIf { it.isNotBlank() }
        ?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
    val coverUrl = track.coverUrl?.trim()?.takeIf { it.isNotBlank() }?.let {
        when {
            it.startsWith("//") -> "https:$it"
            it.startsWith("http://") -> "https://" + it.removePrefix("http://")
            else -> it
        }
    }
    if (coverUrl != null && coverUrl.startsWith("http")) return CoverSource(coverUrl)
    val base = serverUrl?.trimEnd('/')
    if (coverUrl != null && base != null) {
        return CoverSource("$base/${coverUrl.trimStart('/')}", auth)
    }
    if (badge?.kind == BadgeKind.NAS_FILE && base != null && track.recordingId != null) {
        val id = URLEncoder.encode(track.recordingId, "UTF-8")
        return CoverSource("$base/api/cover/$id", auth)
    }
    val local = track.sources.firstOrNull { it.kind == BadgeKind.LOCAL_FILE }
    if (local != null && local.locator.isNotBlank()) {
        return CoverSource(File(local.locator), isLocalAudioFile = true)
    }
    return CoverSource(null)
}

/** 封面图组件：无封面/加载失败显示占位块，不留空白。 */
@Composable
fun CoverImage(
    source: CoverSource,
    title: String,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
) {
    val tokens = LocalMusicFusionTokens.current
    Box(
        // size 参数必须落到布局（此前未用，TvLayout 只传 size 时封面无尺寸）
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(tokens.card),
        contentAlignment = Alignment.Center,
    ) {
        if (source.model == null || source.isLocalAudioFile) {
            // 本地内嵌封面一期展示层先占位（取色已走内嵌图），
            // Coil 自定义 fetcher 接入后此处改 AsyncImage 同 model。
            Text(title.take(1).ifEmpty { "♪" }, color = tokens.onSurfaceMuted)
        } else {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(source.model)
                    .apply { source.headers.forEach { (k, v) -> setHeader(k, v) } }
                    .crossfade(true)
                    .build(),
                contentDescription = "封面：$title",
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/**
 * Coil + Palette 取色实现：小图（128px）解码后 Palette 提取
 * dominant/vibrant；本地音频文件读内嵌封面字节解码。
 * 失败一律返回 null（舞台页回落令牌渐变），不抛错阻断播放。
 */
class CoilCoverPaletteExtractor(private val context: Context) : CoverPaletteExtractor {
    private val loader = ImageLoader(context)

    override suspend fun extract(key: String, source: CoverSource): CoverPalette? {
        val bitmap = loadBitmap(source) ?: return null
        return withContext(Dispatchers.Default) {
            runCatching {
                val palette = Palette.from(bitmap).maximumColorCount(16).generate()
                val dominant = palette.dominantSwatch?.rgb
                    ?: palette.vibrantSwatch?.rgb ?: return@runCatching null
                val accent = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb ?: dominant
                CoverPalette(Color(dominant), Color(accent))
            }.getOrNull()
        }
    }

    private suspend fun loadBitmap(source: CoverSource): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                if (source.isLocalAudioFile) {
                    val file = source.model as? File ?: return@runCatching null
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        val bytes = retriever.embeddedPicture ?: return@runCatching null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } finally {
                        retriever.release()
                    }
                } else {
                    val model = source.model ?: return@runCatching null
                    val request = ImageRequest.Builder(context)
                        .data(model)
                        .size(128)
                        .allowHardware(false) // Palette 需软件 Bitmap
                        .apply { source.headers.forEach { (k, v) -> setHeader(k, v) } }
                        .build()
                    (loader.execute(request) as? SuccessResult)
                        ?.drawable?.let { (it as? android.graphics.drawable.BitmapDrawable)?.bitmap }
                }
            }.getOrNull()
        }
}
