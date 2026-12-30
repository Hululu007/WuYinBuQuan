package com.musicfusion.app.ui

import androidx.compose.ui.graphics.Color
import com.musicfusion.app.ui.theme.CoverSwatchSample
import com.musicfusion.app.ui.theme.contrastRatio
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
