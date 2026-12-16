package com.musicfusion.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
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
    /** 歌词已唱色：主色过亮时压暗、过暗时提亮，保证可读。 */
    val lyricActive: Color,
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
    val start = palette.dominant.darkenTo(0.18f)
    val mid = lerp(start, Color.Black, 0.45f)
    val end = lerp(start, Color.Black, 0.82f)
    val lyric = palette.accent
        .lightenTo(0.35f)
        .let { if (it.luminance() > 0.85f) it.darkenTo(0.85f) else it }
    return StageGradient(start, mid, end, palette.accent, lyric)
}

/** 内存缓存包装：同 recordingId 只取色一次，超上限淘汰最旧。 */
class CachingCoverPaletteExtractor(
    private val delegate: CoverPaletteExtractor,
    private val maxEntries: Int = 64,
) : CoverPaletteExtractor {
    private val cache = LinkedHashMap<String, CoverPalette?>()

    override suspend fun extract(key: String, source: CoverSource): CoverPalette? {
        if (cache.containsKey(key)) return cache[key]
        val result = delegate.extract(key, source)
        cache[key] = result
        while (cache.size > maxEntries) {
            cache.remove(cache.keys.first())
        }
        return result
    }
}
