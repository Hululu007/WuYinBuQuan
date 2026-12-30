package com.musicfusion.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.musicfusion.app.ui.theme.CoverSwatchSample
import com.musicfusion.app.ui.theme.CoverPalette
import com.musicfusion.app.ui.theme.complementaryAccent
import com.musicfusion.app.ui.theme.contrastRatio
import com.musicfusion.app.ui.theme.ensureContrastAgainst
import com.musicfusion.app.ui.theme.stageGradientFrom
import com.musicfusion.app.ui.theme.hslColor
import com.musicfusion.app.ui.theme.GRAY_COVER_FALLBACK_HUE
import com.musicfusion.app.ui.theme.hueDistance
import com.musicfusion.app.ui.theme.immersivePaletteFrom
import com.musicfusion.app.ui.theme.rgbToHsv
import com.musicfusion.app.ui.theme.synthesizeCoverBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix249：色相聚类合成基色、灰封面回落、沉浸调色明度序。 */
class CoverImmersiveTest {

    @Test
    fun `同色相簇合成基色不被背景灰带偏`() {
        // 红色簇（人口多）+ 灰背景（低饱和被过滤）+ 少量蓝
        val base = synthesizeCoverBase(
            listOf(
                CoverSwatchSample(0xC0392B, 600),
                CoverSwatchSample(0xE74C3C, 300),
                CoverSwatchSample(0x808080, 900),
                CoverSwatchSample(0x2471A3, 50),
            ))
        assertNotNull(base)
        val rgb = (base!!.red * 255).toInt() shl 16 or
            ((base.green * 255).toInt() shl 8) or
            (base.blue * 255).toInt()
        val (hue, sat, _) = rgbToHsv(rgb)
        assertTrue("hue=$hue 应近红", hueDistance(hue, 5f) < 25f)
        assertTrue("sat=$sat 应钳制区间", sat in 0.2f..0.8f)
    }

    @Test
    fun `灰封面回落预设色相无样本返回空`() {
        val gray = synthesizeCoverBase(
            listOf(
                CoverSwatchSample(0x808080, 500),
                CoverSwatchSample(0x303030, 300),
            ))
        assertNotNull(gray)
        val rgb = (gray!!.red * 255).toInt() shl 16 or
            ((gray.green * 255).toInt() shl 8) or
            (gray.blue * 255).toInt()
        val (hue, _, _) = rgbToHsv(rgb)
        assertEquals(
            GRAY_COVER_FALLBACK_HUE.toDouble(), hue.toDouble(), 2.0)
        assertNull(synthesizeCoverBase(emptyList()))
    }

    @Test
    fun `沉浸调色深浅明度序`() {
        val base = synthesizeCoverBase(
            listOf(CoverSwatchSample(0x2471A3, 100)))!!
        val dark = immersivePaletteFrom(base, dark = true)
        fun lum(c: androidx.compose.ui.graphics.Color) =
            0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        assertTrue(lum(dark.top) > lum(dark.mid))
        assertTrue(lum(dark.mid) > lum(dark.bottom))
        assertTrue(lum(dark.glow) > lum(dark.top))
        val light = immersivePaletteFrom(base, dark = false)
        assertTrue(lum(light.bottom) > lum(light.mid))
        assertTrue(lum(light.mid) > lum(light.top))
        assertTrue(lum(light.surface) > 0.8f)
    }

    @Test
    fun `全色相前景互补高对比达标`() {
        // fix250：primary/歌词已唱/次要 ≥4.5，secondary/
        // 歌词未唱 ≥3，对 top/mid 最差背景逐一验
        for (hue in 0 until 360 step 5) {
            for (sat in listOf(0.26f, 0.72f)) {
                val base = hslColor(hue.toFloat(), sat, 0.5f)
                for (dark in listOf(true, false)) {
                    val pal = immersivePaletteFrom(base, dark)
                    // fix250 小修 背景集含光晕合成色（文字
                    // 实际所压），全色相对合成背景验
                    val bgs = pal.textBackgrounds
                    assertTrue(bgs.size >= 6)
                    for (c in listOf(
                        pal.primary, pal.lyricActive, pal.muted)) {
                        assertTrue(
                            "fg hue=$hue sat=$sat dark=$dark " +
                                bgs.minOf { contrastRatio(c, it) },
                            bgs.minOf { contrastRatio(c, it) } >= 4.5f)
                    }
                    for (c in listOf(
                        pal.secondary, pal.lyricInactive)) {
                        assertTrue(
                            "fx hue=$hue sat=$sat dark=$dark " +
                                bgs.minOf { contrastRatio(c, it) },
                            bgs.minOf { contrastRatio(c, it) } >= 3.0f)
                    }
                }
            }
        }
    }

    @Test
    fun `红背景前景互补且舞台歌词达标`() {
        // 真机案例：红封面背景下绿歌词/特效反差小
        val red = hslColor(0f, 0.65f, 0.45f)
        val pal = immersivePaletteFrom(red, dark = true)
        val rgb = (pal.primary.red * 255).toInt() shl 16 or
            ((pal.primary.green * 255).toInt() shl 8) or
            (pal.primary.blue * 255).toInt()
        val (fgHue, _, _) = rgbToHsv(rgb)
        assertTrue(
            "fgHue=$fgHue 应远离红背景色相",
            hueDistance(fgHue, 0f) > 90f)
        val gradient = stageGradientFrom(
            CoverPalette(dominant = red, accent = red))
        assertTrue(
            contrastRatio(gradient.lyricActive, gradient.start) >= 4.5f)
        assertTrue(
            contrastRatio(gradient.lyricActive, gradient.mid) >= 4.5f)
        assertTrue(
            contrastRatio(gradient.glow, gradient.mid) >= 3.0f)
        assertTrue(
            contrastRatio(gradient.muted, gradient.start) >= 4.5f)
        // fix250 小修 舞台光晕合成背景上歌词/次要仍达标
        val glowOverStart = gradient.glow.copy(alpha = 0.28f)
            .compositeOver(gradient.start)
        assertTrue(
            contrastRatio(gradient.lyricActive, glowOverStart) >= 4.5f)
        assertTrue(
            contrastRatio(gradient.muted, glowOverStart) >= 4.5f)
    }

    @Test
    fun `舞台未唱色低饱和且对比达标`() {
        // fix253 小修：舞台未唱改背景色相低饱和灰调，
        // 不再向已唱色插值同色系；全色相验饱和低、
        // 色相近背景、对渐变+光晕合成背景 ≥3:1
        for (hue in 0 until 360 step 15) {
            val dominant = hslColor(hue.toFloat(), 0.65f, 0.45f)
            val gradient = stageGradientFrom(
                CoverPalette(dominant = dominant, accent = dominant))
            val rgb = (gradient.lyricInactive.red * 255).toInt() shl 16 or
                ((gradient.lyricInactive.green * 255).toInt() shl 8) or
                (gradient.lyricInactive.blue * 255).toInt()
            val (inactiveHue, inactiveSat, _) = rgbToHsv(rgb)
            assertTrue(
                "hue=$hue inactiveSat=$inactiveSat 应低饱和",
                inactiveSat <= 0.16f)
            assertTrue(
                "hue=$hue inactiveHue=$inactiveHue 应近背景色相",
                hueDistance(inactiveHue, hue.toFloat()) <= 20f)
            val bgs = listOf(
                gradient.start, gradient.mid,
                gradient.glow.copy(alpha = 0.28f)
                    .compositeOver(gradient.start),
                gradient.glow.copy(alpha = 0.28f)
                    .compositeOver(gradient.mid),
            )
            assertTrue(
                "hue=$hue inactive contrast=" +
                    bgs.minOf {
                        contrastRatio(gradient.lyricInactive, it) },
                bgs.minOf {
                    contrastRatio(gradient.lyricInactive, it) } >= 3.0f)
        }
    }

    @Test
    fun `对比度不足自动调整已达标不动`() {
        val bg = hslColor(0f, 0.5f, 0.25f)
        val weak = hslColor(0f, 0.5f, 0.35f)
        val fixed = ensureContrastAgainst(
            weak, listOf(bg), dark = true, minContrast = 4.5f)
        assertTrue(contrastRatio(fixed, bg) >= 4.5f)
        val strong = Color.White
        assertEquals(
            strong,
            ensureContrastAgainst(
                strong, listOf(bg), dark = true, minContrast = 4.5f))
        val comp = complementaryAccent(
            hslColor(120f, 0.6f, 0.5f), listOf(bg),
            dark = true, minContrast = 4.5f)
        assertTrue(contrastRatio(comp, bg) >= 4.5f)
    }

    @Test
    fun `黄封面光晕合成背景白字达标`() {
        // fix250 小修 回归：黄封面光晕未钳制时合成背景
        // 白字仅约 3.8:1，钳制后合成色与前景全达标
        val yellow = hslColor(60f, 0.72f, 0.5f)
        val pal = immersivePaletteFrom(yellow, dark = true)
        for (bg in pal.textBackgrounds) {
            assertTrue(
                "bg=$bg white=" + contrastRatio(bg, Color.White),
                contrastRatio(bg, Color.White) >= 4.5f)
            assertTrue(
                contrastRatio(pal.primary, bg) >= 4.5f)
        }
    }

    @Test
    fun `全色相沉浸调色文字对比度达标`() {
        // fix249 小修：黄/绿等高亮度色相固定明度白字不够，
        // 全色相×饱和两端×深浅逐一验承载文字色 ≥4.5:1
        for (hue in 0 until 360 step 5) {
            for (sat in listOf(0.26f, 0.72f)) {
                val base = hslColor(hue.toFloat(), sat, 0.5f)
                val dark = immersivePaletteFrom(base, dark = true)
                for (c in listOf(
                    dark.top, dark.mid, dark.bottom,
                    dark.surface, dark.card, dark.navigationBar,
                )) {
                    assertTrue(
                        "dark hue=$hue sat=$sat contrast=" +
                            contrastRatio(c, Color.White),
                        contrastRatio(c, Color.White) >= 4.5f)
                }
                val light = immersivePaletteFrom(base, dark = false)
                for (c in listOf(
                    light.top, light.mid, light.bottom,
                    light.surface, light.card, light.navigationBar,
                )) {
                    assertTrue(
                        "light hue=$hue sat=$sat contrast=" +
                            contrastRatio(c, Color.Black),
                        contrastRatio(c, Color.Black) >= 4.5f)
                }
            }
        }
    }
}
