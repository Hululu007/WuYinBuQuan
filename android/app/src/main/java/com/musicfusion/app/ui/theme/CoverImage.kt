package com.musicfusion.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
        // scheme 大小写不敏感（插件返回 HTTP:// 时原逻辑当相对路径
        // 拼到服务端地址后，封面与取色双双失效）
        when {
            it.startsWith("//") -> "https:$it"
            it.startsWith("http://", ignoreCase = true) ->
                "https://" + it.substring("http://".length)
            else -> it
        }
    }
    // data:/content:/file: 是自带数据的完整来源，Coil 可直载，
    // 不能当相对路径拼服务端（拼完必 404 且取色同步失效）
    if (coverUrl != null && (coverUrl.startsWith("http", ignoreCase = true) ||
            coverUrl.startsWith("data:") || coverUrl.startsWith("content:") ||
            coverUrl.startsWith("file:"))
    ) return CoverSource(coverUrl)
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
    /** fix154 播放页大封面无图/加载失败时中央「+」点按搜索或上传。 */
    onPlaceholderClick: (() -> Unit)? = null,
    /** fix246 全屏背景样式：铺满父级（size 参数忽略）。 */
    fillParent: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    var loadFailed by remember(source.model, source.headers, title) {
        mutableStateOf(false)
    }
    var embeddedChecked by remember(source.model) { mutableStateOf(false) }
    var embeddedFound by remember(source.model) { mutableStateOf(false) }
    Box(
        // size 参数必须落到布局（此前未用，TvLayout 只传 size 时封面无尺寸）
        modifier = modifier
            .then(if (fillParent) Modifier.fillMaxSize()
                else Modifier.size(size))
            .clip(RoundedCornerShape(corner))
            .background(tokens.card),
        contentAlignment = Alignment.Center,
    ) {
        // 占位首字垫底：加载中透出、加载失败（https 升级后源站不支持、
        // NAS 404、断网）时不再是空白块——原实现无 placeholder/error，
        // 失败只剩卡片底色，与取色回落令牌渐变叠加成"整页没封面"观感
        if (onPlaceholderClick == null) {
            Text(title.take(1).ifEmpty { "♪" },
                color = tokens.onSurfaceMuted)
        }
        if (source.isLocalAudioFile) {
            // 本地内嵌封面展示与取色同源解码（原展示层只占位，
            // 出现"舞台已按封面取色、封面框却是首字"的断链观感）
            var embedded by remember(source.model) {
                mutableStateOf<Bitmap?>(null)
            }
            LaunchedEffect(source.model) {
                embedded = (source.model as? File)?.let { loadEmbeddedBitmap(it) }
                embeddedFound = embedded != null
                embeddedChecked = true
            }
            embedded?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "封面：$title",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        } else if (source.model != null) {
            var failed by remember(source.model, source.headers, title) {
                mutableStateOf(false)
            }
            // fix128 https 升级后源站不支持时回退 http 重试一次，
            // 不直接灰块造字
            var retryHttp by remember(source.model, title) {
                mutableStateOf(false)
            }
            val model = if (retryHttp &&
                (source.model as? String)?.startsWith("https://") == true)
                "http://" + (source.model as String)
                    .removePrefix("https://")
            else source.model
            if (!failed) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(model)
                        .apply {
                            source.headers.forEach { (k, v) -> setHeader(k, v) }
                        }
                        // 封面走磁盘缓存（fix45 全局 loader 配置）
                        .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .crossfade(true)
                        .build(),
                    contentDescription = "封面：$title",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                    onError = {
                        if (!retryHttp &&
                            (source.model as? String)
                                ?.startsWith("https://") == true)
                            retryHttp = true
                        else { failed = true; loadFailed = true }
                    },
                )
            }
        }
        // fix154 无封面/失败才显中央加号；有图加载中不遮挡、不抢点按
        val unavailable = source.model == null || loadFailed ||
            (source.isLocalAudioFile && embeddedChecked && !embeddedFound)
        if (onPlaceholderClick != null && unavailable) {
            Text(
                "+",
                color = tokens.onSurfaceMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onPlaceholderClick() }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Coil + Palette 取色实现：小图（128px）解码后 Palette 提取
 * dominant/vibrant；本地音频文件读内嵌封面字节解码。
 * 失败一律返回 null（舞台页回落令牌渐变），不抛错阻断播放。
 */
/** 本地音频内嵌封面解码（展示层与取色共用同一来源，避免两处口径漂移）。 */
internal suspend fun loadEmbeddedBitmap(file: File): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val bytes = retriever.embeddedPicture
                    ?: return@runCatching null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

class CoilCoverPaletteExtractor(private val context: Context) : CoverPaletteExtractor {
    private val loader = ImageLoader(context)

    override suspend fun extract(key: String, source: CoverSource): CoverPalette? {
        val bitmap = loadBitmap(source) ?: return null
        return withContext(Dispatchers.Default) {
            runCatching {
                val palette = Palette.from(bitmap).maximumColorCount(16).generate()
                val vibrant = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb
                    ?: palette.darkVibrantSwatch?.rgb
                // fix249 色相聚类合成基色驱动全界面沉浸调色：
                // 过滤低饱和/过暗、色相差≤20°聚类、圆周加权平均；
                // 灰封面回落预设色相。无色块才回落 vibrant/dominant。
                val base = synthesizeCoverBase(
                    palette.swatches.map {
                        CoverSwatchSample(it.rgb, it.population)
                    })
                val dom = palette.dominantSwatch?.rgb
                val dominant = base ?: when {
                    dom == null -> vibrant?.let { Color(it) }
                    vibrant != null && isNearMono(dom) && !isNearMono(vibrant) ->
                        Color(vibrant)
                    else -> Color(dom)
                } ?: return@runCatching null
                val accent = vibrant?.let { Color(it) } ?: dominant
                CoverPalette(dominant, accent)
            }.getOrNull()
        }
    }

    private suspend fun loadBitmap(source: CoverSource): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                if (source.isLocalAudioFile) {
                    val file = source.model as? File ?: return@runCatching null
                    loadEmbeddedBitmap(file)
                } else {
                    val model = source.model ?: return@runCatching null
                    val request = ImageRequest.Builder(context)
                        .data(model)
                        .size(128)
                        .allowHardware(false) // Palette 需软件 Bitmap
                        .apply { source.headers.forEach { (k, v) -> setHeader(k, v) } }
                        .build()
                    (loader.execute(request) as? SuccessResult)
                        ?.drawable?.let { drawableToBitmap(it) }
                }
            }.getOrNull()
        }
}

/** 近白/近黑/低饱和灰：dominant 落在此区时多半是封面背景而非氛围色。 */
private fun isNearMono(rgb: Int): Boolean {
    val r = (rgb shr 16) and 0xFF
    val g = (rgb shr 8) and 0xFF
    val b = rgb and 0xFF
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    return maxC > 235 || maxC < 24 || (maxC - minC) < 14
}

/**
 * Drawable -> Bitmap：Coil 对部分格式（动图首帧/矢量/带变换的图）
 * 返回非 BitmapDrawable，原强转失败即取色 null；统一经 Canvas 栅格化。
 */
private fun drawableToBitmap(
    drawable: android.graphics.drawable.Drawable,
): Bitmap? {
    (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        ?.let { return it }
    val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 128
    val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 128
    return runCatching {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bmp
    }.getOrNull()
}
