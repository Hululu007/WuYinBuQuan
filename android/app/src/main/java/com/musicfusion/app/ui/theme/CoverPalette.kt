package com.musicfusion.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.pow

/**
 * 封面取色接入舞台主题（静态代码未编译）：
 * - [CoverPaletteExtractor] 真实现为 CoilCoverPaletteExtractor
 *   （Coil 加载封面 + AndroidX Palette 取色，见 CoverImage.kt），
 *   无封面或取色失败返回 null，
 *   舞台页回落令牌占位渐变（StageTokens.stageGradient*）。
 * - [stageGradientFrom] 纯逻辑：由主色生成深色沉浸三段渐变并保证
 *   白字歌词对比度（压暗到相对亮度上限），经典主题不使用本渐变。
 * - 取色结果按 recordingId 缓存（内存 LRU 上限 64），切歌不重复解码。
 */

/** 封面调色结果：主色（氛围）+ 辅色（光晕/高亮），均为不透明色。 */
data class CoverPalette(val dominant: Color, val accent: Color)

interface CoverPaletteExtractor {
    /**
     * 按封面来源取色（来源解析见 CoverImage.kt resolveCover）；
     * 无封面或失败返回 null，舞台页回落令牌渐变。
     * 真实现 CoilCoverPaletteExtractor（Coil 加载 + Palette 提取）。
     */
    suspend fun extract(key: String, source: CoverSource): CoverPalette?
}

/** 三段渐变 + 光晕色，供 StagePlayer 背景与径向光晕使用。 */
data class StageGradient(
    val start: Color,
    val mid: Color,
    val end: Color,
    val glow: Color,
    /** 歌词已唱色：辅色提亮到可读区间（舞台页 LyricBlock 必须消费，
     *  否则取色只换背景、歌词仍是令牌白，联动断链）。 */
    val lyricActive: Color,
    /** 歌词未唱/上下行色：由已唱色向中段底色混合，保证弱化但可读
     *  （令牌 lyricInactive 在亮色封面渐变上对比度仅约 2.4:1）。 */
    val lyricInactive: Color,
    /** 歌手/译文/次要控件色：主色向白混合（令牌 muted 在亮封面
     *  渐变起始段对比度仅约 1.8:1）。 */
    val muted: Color,
)

private fun Color.luminance(): Float {
    fun channel(c: Float): Float =
        if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    return 0.2126f * channel(red) + 0.7152f * channel(green) + 0.0722f * channel(blue)
}

/** 把颜色压暗到相对亮度不超过 [maxLuminance]（白字对比度保底）。 */
fun Color.darkenTo(maxLuminance: Float): Color {
    if (luminance() <= maxLuminance) return this
    var lo = 0f
    var hi = 1f
    repeat(16) {
        val midF = (lo + hi) / 2f
        val candidate = lerp(Color.Black, this, midF)
        if (candidate.luminance() <= maxLuminance) lo = midF else hi = midF
    }
    return lerp(Color.Black, this, lo)
}

fun Color.lightenTo(minLuminance: Float): Color {
    if (luminance() >= minLuminance) return this
    var lo = 0f
    var hi = 1f
    repeat(16) {
        val midF = (lo + hi) / 2f
        val candidate = lerp(this, Color.White, midF)
        if (candidate.luminance() >= minLuminance) hi = midF else lo = midF
    }
    return lerp(this, Color.White, hi)
}

/**
 * 主色 → 舞台渐变：start 为主色压暗、mid 更深、end 近黑；
 * glow 用辅色（缺省主色）带透明度由调用方 copy(alpha)；
 * lyricActive 提亮到可读区间。纯函数，可单测（CI 步补 JVM 测试）。
 */
fun stageGradientFrom(palette: CoverPalette): StageGradient {
    // 起始段亮度上限 0.10（原 0.18 时白字对比度仅 4.57:1，
    // 再叠 0.28 光晕即跌破 4.5；0.10 时白字约 7:1，标题/顶栏安全）
    val start = palette.dominant.darkenTo(0.10f)
    val mid = lerp(start, Color.Black, 0.45f)
    val end = lerp(start, Color.Black, 0.82f)
    val lyric = palette.accent
        .lightenTo(0.40f)
        .let { if (it.luminance() > 0.85f) it.darkenTo(0.85f) else it }
    // 未唱色：已唱色与中段底色各半——保留封面色相、明显弱于已唱，
    // 对中段底色对比度约 3:1 以上（大字弱化行可读下限）
    val inactive = lerp(mid, lyric, 0.55f).lightenTo(0.20f)
    // 次要文字：起始段向白混合 78%，亮度保底 0.38
    // （Node mock 8 组封面色验证：对起始段对比度均 >=4.5:1）
    val muted = lerp(start, Color.White, 0.78f).lightenTo(0.38f)
    return StageGradient(
        start, mid, end, palette.accent, lyric, inactive, muted)
}

/** 内存缓存包装：同 recordingId 只取色一次，超上限淘汰最旧。 */
class CachingCoverPaletteExtractor(
    private val delegate: CoverPaletteExtractor,
    private val maxEntries: Int = 64,
) : CoverPaletteExtractor {
    // accessOrder=true 才是真 LRU（原实现只按插入序淘汰=FIFO，
    // 常播曲目仍会被挤掉）；LinkedHashMap 非线程安全，读写加锁，
    // delegate 的挂起取色在锁外执行不阻塞其他曲目。
    private val cache = LinkedHashMap<String, CoverPalette>(16, 0.75f, true)

    override suspend fun extract(key: String, source: CoverSource): CoverPalette? {
        synchronized(cache) { cache[key]?.let { return it } }
        val result = delegate.extract(key, source)
        // 失败（null）不缓存：断网/未连服务端/token 过期都是暂时态，
        // 缓存 null 会让该曲整个会话再也取不到色、舞台永远回落令牌渐变
        if (result != null) synchronized(cache) {
            cache[key] = result
            while (cache.size > maxEntries) {
                cache.remove(cache.keys.first())
            }
        }
        return result
    }
}

/**
 * fix249 封面取色全局跟随（单色相驱动沉浸调色）：
 * 色块先过滤低饱和/过暗，再按色相差 ≤20° 聚类取总权重最大簇，
 * 簇内色相圆周加权平均合成一个基色——比直接用 dominant 真实
 * 色块更统一，不易被封面背景色带偏。灰封面无合格色块时回落
 * 预设色相（品牌绿 150°），不让全界面变灰。
 */

/** Palette 色块样本：RGB + 人口占比计数。 */
data class CoverSwatchSample(val rgb: Int, val population: Int)

/** 灰封面回落预设色相（品牌绿）。 */
const val GRAY_COVER_FALLBACK_HUE = 150f

/** RGB → HSV（h 0..360，s/v 0..1）。 */
fun rgbToHsv(rgb: Int): Triple<Float, Float, Float> {
    val r = ((rgb shr 16) and 0xFF) / 255f
    val g = ((rgb shr 8) and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val hue = when {
        delta == 0f -> 0f
        maxC == r -> (60f * ((g - b) / delta) + 360f) % 360f
        maxC == g -> 60f * ((b - r) / delta) + 120f
        else -> 60f * ((r - g) / delta) + 240f
    }
    val sat = if (maxC == 0f) 0f else delta / maxC
    return Triple(hue, sat, maxC)
}

/** HSL → Color（h 0..360，s/l 0..1）。 */
fun hslColor(hue: Float, saturation: Float, lightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f / 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    if (s == 0f) return Color(l, l, l)
    val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
    val p = 2f * l - q
    fun channel(t0: Float): Float {
        var t = t0
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 1f / 2f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
    return Color(channel(h + 1f / 3f), channel(h), channel(h - 1f / 3f))
}

/** 两色相圆周差（0..180）。 */
fun hueDistance(a: Float, b: Float): Float {
    val d = kotlin.math.abs(a - b) % 360f
    return if (d > 180f) 360f - d else d
}

/**
 * 色块 → 合成基色。无样本返回 null（取色失败回落令牌）；
 * 有样本但全被过滤（灰封面）返回预设色相基色；
 * 最大簇权重占比 <6% 同样回落预设，不拿噪点色驱动全界面。
 */
fun synthesizeCoverBase(samples: List<CoverSwatchSample>): Color? {
    if (samples.isEmpty()) return null
    data class Weighted(
        val hue: Float, val sat: Float, val value: Float, val weight: Double,
    )
    val totalPopulation = samples.sumOf { it.population }.coerceAtLeast(1)
    val qualified = samples.mapNotNull { sample ->
        val (hue, sat, value) = rgbToHsv(sample.rgb)
        if (sat < 0.08f || value < 0.2f) null
        else Weighted(
            hue, sat, value,
            (sample.population.toDouble() / totalPopulation) *
                (0.15 + sat) *
                (0.2 + value).toDouble().pow(1.5),
        )
    }
    if (qualified.isEmpty()) {
        return hslColor(GRAY_COVER_FALLBACK_HUE, 0.45f, 0.5f)
    }
    // 以每个色块为簇心聚类（色相差 ≤20°），取总权重最大簇
    val bestCluster = qualified.map { center ->
        qualified.filter { hueDistance(it.hue, center.hue) <= 20f }
    }.maxByOrNull { cluster -> cluster.sumOf { it.weight } }
        ?: return hslColor(GRAY_COVER_FALLBACK_HUE, 0.45f, 0.5f)
    val clusterWeight = bestCluster.sumOf { it.weight }
    val totalWeight = qualified.sumOf { it.weight }
    if (totalWeight <= 0.0 || clusterWeight / totalWeight < 0.06) {
        return hslColor(GRAY_COVER_FALLBACK_HUE, 0.45f, 0.5f)
    }
    // 色相圆周加权平均（cos/sin），饱和/明度加权平均
    var cosSum = 0.0
    var sinSum = 0.0
    var satSum = 0.0
    var valueSum = 0.0
    for (item in bestCluster) {
        val rad = Math.toRadians(item.hue.toDouble())
        cosSum += kotlin.math.cos(rad) * item.weight
        sinSum += kotlin.math.sin(rad) * item.weight
        satSum += item.sat * item.weight
        valueSum += item.value * item.weight
    }
    var hue = Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)).toFloat()
    if (hue < 0f) hue += 360f
    val sat = (satSum / clusterWeight).toFloat().coerceIn(0.26f, 0.72f)
    val lightness = (valueSum / clusterWeight).toFloat()
        .coerceIn(0.3f, 0.65f)
    return hslColor(hue, sat, lightness)
}

/** 全界面沉浸调色：三段渐变 + 光晕 + 表面/卡片/底栏同色相派生。 */
data class ImmersivePalette(
    val top: Color,
    val mid: Color,
    val bottom: Color,
    val glow: Color,
    val surface: Color,
    val card: Color,
    val navigationBar: Color,
)

/** WCAG 对比度（相对亮度比），供沉浸调色钳制与单测共用。 */
fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + 0.05f) / (lo + 0.05f)
}

/**
 * fix249 小修 对比度钳制：同 HSL 明度下黄/绿等色相相对亮度
 * 远高于蓝/紫，深色 top 明度 30% 时白字对比度不足 4.5:1。
 * 二分调明度（深色只压暗、浅色只提亮）到与文字色对比度
 * ≥4.5:1 为止，色相/饱和不变，不靠固定明度猜可读性。
 */
fun hslColorForContrast(
    hue: Float, saturation: Float, lightness: Float, dark: Boolean,
): Color {
    val text = if (dark) Color.White else Color.Black
    val base = hslColor(hue, saturation, lightness)
    if (contrastRatio(base, text) >= 4.5f) return base
    var lo = if (dark) 0f else lightness
    var hi = if (dark) lightness else 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = hslColor(hue, saturation, mid)
        if (contrastRatio(candidate, text) >= 4.5f) {
            if (dark) lo = mid else hi = mid
        } else {
            if (dark) hi = mid else lo = mid
        }
    }
    return hslColor(hue, saturation, if (dark) lo else hi)
}

/**
 * 基色 → 沉浸调色（只留色相，饱和钳制；深色明度
 * top/mid/bottom/glow=30/16/7/52%，浅色 86/92/96/72%
 * 且饱和按比例缩放；承载文字的背景/表面/卡片/底栏再经
 * [hslColorForContrast] 钳到文字对比度 ≥4.5:1，光晕不承载
 * 文字不钳制保留氛围）。
 */
fun immersivePaletteFrom(base: Color, dark: Boolean): ImmersivePalette {
    val rgb = (base.red * 255).toInt() shl 16 or
        ((base.green * 255).toInt() shl 8) or (base.blue * 255).toInt()
    val (hue, sat, _) = rgbToHsv(rgb)
    val s = sat.coerceIn(0.26f, 0.72f)
    return if (dark) {
        ImmersivePalette(
            top = hslColorForContrast(hue, s, 0.30f, dark = true),
            mid = hslColorForContrast(
                hue, minOf(s, 0.50f), 0.16f, dark = true),
            bottom = hslColorForContrast(
                hue, minOf(s, 0.40f), 0.07f, dark = true),
            glow = hslColor(hue, minOf(s + 0.10f, 0.80f), 0.52f),
            surface = hslColorForContrast(
                hue, minOf(s, 0.45f), 0.14f, dark = true),
            card = hslColorForContrast(
                hue, minOf(s, 0.45f), 0.18f, dark = true),
            navigationBar = hslColorForContrast(
                hue, minOf(s, 0.40f), 0.09f, dark = true),
        )
    } else {
        val ls = s * 0.58f
        ImmersivePalette(
            top = hslColorForContrast(hue, ls, 0.86f, dark = false),
            mid = hslColorForContrast(hue, ls, 0.92f, dark = false),
            bottom = hslColorForContrast(
                hue, ls * 0.6f, 0.96f, dark = false),
            glow = hslColor(hue, minOf(ls + 0.10f, 0.80f), 0.72f),
            surface = hslColorForContrast(
                hue, ls * 0.5f, 0.97f, dark = false),
            card = hslColorForContrast(
                hue, ls * 0.6f, 0.94f, dark = false),
            navigationBar = hslColorForContrast(
                hue, ls * 0.5f, 0.95f, dark = false),
        )
    }
}
