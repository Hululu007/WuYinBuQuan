package com.musicfusion.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 双界面主题（一期主题步，静态代码未编译验证）：
 * - 经典（MusicFree 风）：浅色、高密度、小圆角，工具页信息优先；
 * - 歌词舞台（Folia 风）：深色沉浸、大字、大圆角，歌词优先。
 * 工具页（发现/曲库/电台/我的）共用同一套布局，只随全局风格换
 * 配色/密度/字号；播放页可独立选风格（[PlayerStyle]），不跟随全局。
 * 封面取色氛围后续步接入：届时以封面调色板覆盖 stageGradient*
 * 与 lyricActive 即可，令牌结构不变。
 */

/** 全局界面风格。name 即 app_settings 落盘值，勿改名。 */
enum class ThemeStyle(val label: String, val description: String) {
    CLASSIC("经典", "MusicFree 风 · 浅色高密度"),
    STAGE("歌词舞台", "Folia 风 · 深色沉浸大字"),
}

/** 播放页独立风格：默认跟随全局，也可单独固定一种。 */
enum class PlayerStyle(val label: String) {
    FOLLOW_GLOBAL("跟随全局"),
    CLASSIC("经典"),
    STAGE("歌词舞台"),
    ;

    /** 解析为实际生效的 [ThemeStyle]。 */
    fun resolve(global: ThemeStyle): ThemeStyle = when (this) {
        FOLLOW_GLOBAL -> global
        CLASSIC -> ThemeStyle.CLASSIC
        STAGE -> ThemeStyle.STAGE
    }
}

/**
 * 主题令牌：颜色 / 字号 / 圆角 / 间距一处定义，两套实例。
 * 页面只读令牌，不再硬编码 dp/sp/Color；MaterialTheme 的
 * colorScheme/typography/shapes 由令牌映射（见 [MusicFusionTheme]），
 * 保证未令牌化的 Material 组件（导航栏、弹层、开关等）也同步换色。
 */
data class MusicFusionTokens(
    val style: ThemeStyle,
    val isDark: Boolean,
    // 颜色
    val background: Color,
    val surface: Color,
    /** 卡片底色（比 surface 略深/略亮一档）。 */
    val card: Color,
    val onBackground: Color,
    val onSurface: Color,
    /** 次要文字（歌手、专辑、说明）。 */
    val onSurfaceMuted: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val outline: Color,
    /** 歌词已唱部分 / 当前行。 */
    val lyricActive: Color,
    /** 歌词未唱部分 / 上下行弱化。 */
    val lyricInactive: Color,
    /** 舞台播放页氛围渐变（封面取色接入前为占位色）。 */
    val stageGradientStart: Color,
    val stageGradientMid: Color,
    val stageGradientEnd: Color,
    /** 舞台页控件弱化透明度（经典为 1f 不弱化）。 */
    val controlAlpha: Float,
    // 间距
    val screenPadding: Dp,
    val sectionSpacing: Dp,
    val itemSpacing: Dp,
    val cardPadding: Dp,
    val chipSpacing: Dp,
    // 圆角
    val cardRadius: Dp,
    val buttonRadius: Dp,
    val miniPlayerRadius: Dp,
    // 字号
    val titleSize: TextUnit,
    val sectionTitleSize: TextUnit,
    val itemTitleSize: TextUnit,
    val bodySize: TextUnit,
    val captionSize: TextUnit,
    val playerTitleSize: TextUnit,
    val lyricCurrentSize: TextUnit,
    val lyricNextSize: TextUnit,
    val lyricTranslationSize: TextUnit,
    // 展示区高度（MV/K歌页列表与音高图，舞台主题放大）
    val dialogListMaxHeight: Dp,
    val pitchChartHeight: Dp,
    val candidateListMaxHeight: Dp,
    val queueListMaxHeight: Dp,
)

/** 经典：浅色、高密度、小圆角。 */
val ClassicTokens = MusicFusionTokens(
    style = ThemeStyle.CLASSIC,
    isDark = false,
    background = Color(0xFFF6F7F9),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    onBackground = Color(0xFF191C20),
    onSurface = Color(0xFF191C20),
    onSurfaceMuted = Color(0xFF6B7280),
    primary = Color(0xFF0E7C66),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF3E6AE1),
    outline = Color(0xFFD8DCE3),
    lyricActive = Color(0xFF0E7C66),
    lyricInactive = Color(0xFF9AA1AD),
    stageGradientStart = Color(0xFFE8F2EF),
    stageGradientMid = Color(0xFFF6F7F9),
    stageGradientEnd = Color(0xFFFFFFFF),
    controlAlpha = 1f,
    screenPadding = 16.dp,
    sectionSpacing = 12.dp,
    itemSpacing = 8.dp,
    cardPadding = 12.dp,
    chipSpacing = 6.dp,
    cardRadius = 8.dp,
    buttonRadius = 8.dp,
    miniPlayerRadius = 8.dp,
    titleSize = 20.sp,
    sectionTitleSize = 16.sp,
    itemTitleSize = 15.sp,
    bodySize = 14.sp,
    captionSize = 12.sp,
    playerTitleSize = 22.sp,
    lyricCurrentSize = 20.sp,
    lyricNextSize = 15.sp,
    lyricTranslationSize = 13.sp,
    dialogListMaxHeight = 420.dp,
    pitchChartHeight = 140.dp,
    candidateListMaxHeight = 180.dp,
    queueListMaxHeight = 360.dp,
)

/** 歌词舞台：深色沉浸、大字、大圆角、宽间距。 */
val StageTokens = MusicFusionTokens(
    style = ThemeStyle.STAGE,
    isDark = true,
    background = Color(0xFF0B0E1A),
    surface = Color(0xFF151A2E),
    card = Color(0xFF1A2038),
    onBackground = Color(0xFFF2F4FF),
    onSurface = Color(0xFFF2F4FF),
    onSurfaceMuted = Color(0xFF9AA3C7),
    primary = Color(0xFF8B7CFF),
    onPrimary = Color(0xFF120E2E),
    secondary = Color(0xFF4DD8E6),
    outline = Color(0xFF2C3352),
    lyricActive = Color(0xFFFFFFFF),
    lyricInactive = Color(0xFF6E77A3),
    stageGradientStart = Color(0xFF2A2160),
    stageGradientMid = Color(0xFF141A38),
    stageGradientEnd = Color(0xFF070912),
    controlAlpha = 0.82f,
    screenPadding = 24.dp,
    sectionSpacing = 20.dp,
    itemSpacing = 14.dp,
    cardPadding = 18.dp,
    chipSpacing = 10.dp,
    cardRadius = 20.dp,
    buttonRadius = 16.dp,
    miniPlayerRadius = 20.dp,
    titleSize = 26.sp,
    sectionTitleSize = 19.sp,
    itemTitleSize = 17.sp,
    bodySize = 16.sp,
    captionSize = 13.sp,
    playerTitleSize = 28.sp,
    lyricCurrentSize = 32.sp,
    lyricNextSize = 18.sp,
    lyricTranslationSize = 15.sp,
    dialogListMaxHeight = 480.dp,
    pitchChartHeight = 180.dp,
    candidateListMaxHeight = 220.dp,
    queueListMaxHeight = 420.dp,
)

fun tokensFor(style: ThemeStyle): MusicFusionTokens = when (style) {
    ThemeStyle.CLASSIC -> ClassicTokens
    ThemeStyle.STAGE -> StageTokens
}

/** 当前生效令牌；无主题包裹时回落经典（预览/兜底）。 */
val LocalMusicFusionTokens = staticCompositionLocalOf { ClassicTokens }

/** 当前生效的全局（或播放页子树内覆盖后的）风格。 */
val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.CLASSIC }

/**
 * 主题入口：令牌 → MaterialTheme（colorScheme/typography/shapes）
 * 并经 CompositionLocal 下发令牌本身。播放页独立风格即在
 * 全局主题内再嵌一层本函数覆盖子树（见 PlayerScreen）。
 */
@Composable
fun MusicFusionTheme(
    style: ThemeStyle,
    content: @Composable () -> Unit,
) {
    val tokens = tokensFor(style)
    val colorScheme = if (tokens.isDark) {
        darkColorScheme(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            secondary = tokens.secondary,
            background = tokens.background,
            onBackground = tokens.onBackground,
            surface = tokens.surface,
            onSurface = tokens.onSurface,
            surfaceVariant = tokens.card,
            onSurfaceVariant = tokens.onSurfaceMuted,
            outline = tokens.outline,
        )
    } else {
        lightColorScheme(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            secondary = tokens.secondary,
            background = tokens.background,
            onBackground = tokens.onBackground,
            surface = tokens.surface,
            onSurface = tokens.onSurface,
            surfaceVariant = tokens.card,
            onSurfaceVariant = tokens.onSurfaceMuted,
            outline = tokens.outline,
        )
    }
    val typography = Typography(
        headlineSmall = TextStyle(
            fontSize = tokens.titleSize, fontWeight = FontWeight.Bold,
        ),
        titleMedium = TextStyle(
            fontSize = tokens.sectionTitleSize, fontWeight = FontWeight.SemiBold,
        ),
        titleSmall = TextStyle(
            fontSize = tokens.itemTitleSize, fontWeight = FontWeight.Medium,
        ),
        bodyLarge = TextStyle(fontSize = tokens.bodySize),
        bodyMedium = TextStyle(fontSize = tokens.bodySize),
        bodySmall = TextStyle(fontSize = tokens.captionSize),
        labelLarge = TextStyle(fontSize = tokens.bodySize),
        labelMedium = TextStyle(fontSize = tokens.captionSize),
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(tokens.buttonRadius / 2),
        small = RoundedCornerShape(tokens.buttonRadius),
        medium = RoundedCornerShape(tokens.cardRadius),
        large = RoundedCornerShape(tokens.cardRadius + 4.dp),
        extraLarge = RoundedCornerShape(tokens.cardRadius + 8.dp),
    )
    CompositionLocalProvider(
        LocalMusicFusionTokens provides tokens,
        LocalThemeStyle provides style,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content,
        )
    }
}

/** 主题设置快照：全局风格 + 播放页独立风格。 */
data class ThemeSettings(
    val themeStyle: ThemeStyle = ThemeStyle.CLASSIC,
    val playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
)

/**
 * 主题持久化：app_settings 两键（theme.style / theme.player_style，
 * 存枚举 name）。启动异步恢复（恢复前先以默认经典渲染，避免阻塞
 * 首帧）；切换先乐观更新 StateFlow 再落盘，UI 即时换肤。
 * 与 ServerConfigStore 同模式（同表不同键，互不干扰）。
 */
class ThemeStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ThemeSettings())
    val state: StateFlow<ThemeSettings> = _state.asStateFlow()

    /** 用户已手动切换则启动恢复不再覆盖（防 load 慢于首次切换）。 */
    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val themeStyle = dao.get(KEY_THEME_STYLE)
            ?.let { name -> ThemeStyle.entries.firstOrNull { it.name == name } }
            ?: ThemeStyle.CLASSIC
        val playerStyle = dao.get(KEY_PLAYER_STYLE)
            ?.let { name -> PlayerStyle.entries.firstOrNull { it.name == name } }
            ?: PlayerStyle.FOLLOW_GLOBAL
        if (!userChanged) _state.value = ThemeSettings(themeStyle, playerStyle)
    }

    fun setThemeStyle(style: ThemeStyle) {
        userChanged = true
        _state.update { it.copy(themeStyle = style) }
        scope.launch { runCatching { dao.put(AppSettingRow(KEY_THEME_STYLE, style.name)) } }
    }

    fun setPlayerStyle(style: PlayerStyle) {
        userChanged = true
        _state.update { it.copy(playerStyle = style) }
        scope.launch { runCatching { dao.put(AppSettingRow(KEY_PLAYER_STYLE, style.name)) } }
    }

    companion object {
        const val KEY_THEME_STYLE = "theme.style"
        const val KEY_PLAYER_STYLE = "theme.player_style"
    }
}
