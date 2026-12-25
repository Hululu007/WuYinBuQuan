package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** fix102 格式探测：混淆导出 module[解码(...)] 认 MusicFree。 */
class PluginFormatDetectorTest {
    @Test fun plainMusicFree() {
        assertEquals(PluginFormat.MUSICFREE,
            PluginFormatDetector.detect(
                "module.exports = { platform: 'x' };"))
        assertEquals(PluginFormat.MUSICFREE,
            PluginFormatDetector.detect(
                "exports.search = async () => [];"))
    }

    @Test fun obfuscatedBracketExport() {
        // hebijunge 混淆形态（真机 59 个全判无法识别）
        assertEquals(PluginFormat.MUSICFREE,
            PluginFormatDetector.detect(
                "(function(){})();module[_0x5d7e74(0x44e,'&dFO')]" +
                    "={'name':_0x1(0x1),'platform':_0x2(0x2)};"))
        assertEquals(PluginFormat.MUSICFREE,
            PluginFormatDetector.detect(
                "module[_0x4c2bec(\"]nFl\",787)]=plugin;"))
        assertEquals(PluginFormat.MUSICFREE,
            PluginFormatDetector.detect(
                "exports['search'] = async () => [];"))
    }

    @Test fun lxStillFirst() {
        assertEquals(PluginFormat.LX,
            PluginFormatDetector.detect(
                "/**\n * @name 测试源\n */\n" +
                    "lx.on(lx.EVENT_NAMES.request, () => {});"))
    }

    @Test fun manifestJsonNotPlugin() {
        assertNull(PluginFormatDetector.detect(
            """{"name":"清单","plugins":[{"name":"a","url":"https://x/a.js"}]}"""))
        assertNull(PluginFormatDetector.detect("hello world"))
    }
}
