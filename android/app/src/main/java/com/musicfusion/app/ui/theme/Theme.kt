package com.musicfusion.app.ui.theme

import androidx.compose.ui.draw.drawBehind

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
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
 * 界面主题 = 风格 × 白天/黑夜模式（fix25，fix31 增原型）：
 * - 经典（MusicFree 风）：高密度、小圆角，工具页信息优先；
 * - 圆角：大圆角卡片与播放条，黑夜为当前版暗黑搭配；
 * - 原型：按设计原型原样配色，黑夜带蓝/青绿双光晕背景、
 *   半透明卡片与贴底底部菜单；
 * - 歌词舞台（Folia 风）：大字、大圆角、宽间距，歌词优先。
 * 白天/黑夜与风格正交：每种风格都有浅/深两套令牌，模式可
 * 白天、黑夜或跟随系统。工具页共用布局，只换令牌；播放页可
 * 独立选风格（[PlayerStyle]），模式仍随全局。
 */

/** 全局界面风格。name 即 app_settings 落盘值，勿改名。 */
enum class ThemeStyle(val label: String, val description: String) {
    CLASSIC("经典", "MusicFree 风 · 高密度小圆角"),
    ROUNDED("圆角", "大圆角卡片与播放条"),
    PROTOTYPE("原型", "原型原样 · 背景光晕与半透明卡片"),
    STAGE("歌词舞台", "Folia 风 · 大字沉浸"),
}

/** 白天/黑夜模式，与风格正交；默认白天（旧版本观感不变）。 */
enum class ThemeMode(val label: String) {
    LIGHT("白天"),
    DARK("黑夜"),
    SYSTEM("跟随系统"),
}

/** 播放页独立风格：默认跟随全局，也可单独固定一种。 */
enum class PlayerStyle(val label: String) {
    FOLLOW_GLOBAL("跟随全局"),
    CLASSIC("经典"),
    ROUNDED("圆角"),
    PROTOTYPE("原型"),
    STAGE("歌词舞台"),
    ;

    /** 解析为实际生效的 [ThemeStyle]。 */
    fun resolve(global: ThemeStyle): ThemeStyle = when (this) {
        FOLLOW_GLOBAL -> global
        CLASSIC -> ThemeStyle.CLASSIC
        ROUNDED -> ThemeStyle.ROUNDED
        PROTOTYPE -> ThemeStyle.PROTOTYPE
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
    /** 背景右上光晕（原型推荐蓝光，其余透明）。 */
    val backgroundGlowTop: Color = Color.Transparent,
    /** 背景左下光晕（原型推荐青绿光，其余透明）。 */
    val backgroundGlowBottom: Color = Color.Transparent,
    /** 底部菜单底色，null = 用 surface。 */
    val navigationBar: Color? = null,
    /** 底部菜单未选中色，null = 用 onSurfaceMuted。 */
    val navigationUnselected: Color? = null,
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
) {
    /**
     * fix258 歌曲卡底色：与页面背景形成色差。深色/取色
     * 背景下比底色亮一档（向前景混 14%），浅色下向白
     * 提亮；全主题与全自动跟随封面都保色差。
     */
    val songCardBackground: Color
        get() = if (isDark) lerp(background, onBackground, 0.14f)
            else lerp(card.compositeOver(background), Color.White, 0.4f)

    /** fix258 歌曲卡描边：前景色 38%，同设置卡口径。 */
    val songCardBorderColor: Color
        get() = onSurface.copy(alpha = 0.38f)
}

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

/** 经典黑夜：经典密度/圆角 + 深色配色。 */
val ClassicDarkTokens = ClassicTokens.copy(
    isDark = true,
    background = Color(0xFF101418),
    surface = Color(0xFF171C22),
    card = Color(0xFF1B2129),
    onBackground = Color(0xFFE8ECEF),
    onSurface = Color(0xFFE8ECEF),
    onSurfaceMuted = Color(0xFF9AA5B1),
    primary = Color(0xFF2FBF9B),
    onPrimary = Color(0xFF04241B),
    secondary = Color(0xFF7AA2FF),
    outline = Color(0xFF2A323C),
    lyricActive = Color(0xFF2FBF9B),
    lyricInactive = Color(0xFF6E7A86),
    stageGradientStart = Color(0xFF12332B),
    stageGradientMid = Color(0xFF101418),
    stageGradientEnd = Color(0xFF0B0E11),
)

/** 圆角白天：原型大圆角（卡片 20dp、播放条 24dp）+ 浅色配色。 */
val RoundedTokens = ClassicTokens.copy(
    style = ThemeStyle.ROUNDED,
    background = Color(0xFFF2F5F4),
    itemSpacing = 10.dp,
    cardPadding = 14.dp,
    cardRadius = 20.dp,
    buttonRadius = 14.dp,
    miniPlayerRadius = 24.dp,
)

/** 圆角黑夜：当前版暗黑搭配（底 #0D1119、强调 #7EE0C3），保留与原型推荐对比。 */
val RoundedDarkTokens = RoundedTokens.copy(
    isDark = true,
    background = Color(0xFF0D1119),
    surface = Color(0xFF151B26),
    card = Color(0xFF18202E),
    onBackground = Color(0xFFEEF3F2),
    onSurface = Color(0xFFEEF3F2),
    onSurfaceMuted = Color(0xFF93A1B3),
    primary = Color(0xFF7EE0C3),
    onPrimary = Color(0xFF06231A),
    secondary = Color(0xFF8AB4FF),
    outline = Color(0xFF26303F),
    lyricActive = Color(0xFF7EE0C3),
    lyricInactive = Color(0xFF5F6E82),
    stageGradientStart = Color(0xFF123B30),
    stageGradientMid = Color(0xFF0D1119),
    stageGradientEnd = Color(0xFF080B10),
)

/**
 * 原型黑夜：按设计原型 CSS 原样移植。底 #0B0E14 + 右上蓝光晕
 * rgba(64,110,190,.28) + 左下青绿光晕 rgba(38,150,125,.22)；
 * 卡片白 5.5% alpha、边框白 9% alpha、强调 #7EE0C3；
 * 底部菜单 rgba(10,13,20,.92) 贴底延伸进安全区。
 */
val PrototypeTokens = RoundedDarkTokens.copy(
    style = ThemeStyle.PROTOTYPE,
    background = Color(0xFF0B0E14),
    surface = Color(0x0EFFFFFF),
    card = Color(0x0EFFFFFF),
    onBackground = Color(0xFFEEF2F8),
    onSurface = Color(0xFFEEF2F8),
    onSurfaceMuted = Color(0xFF9AA7BA),
    primary = Color(0xFF7EE0C3),
    onPrimary = Color(0xFF0B1410),
    secondary = Color(0xFF8AB8FF),
    outline = Color(0x17FFFFFF),
    backgroundGlowTop = Color(0x47406EBE),
    backgroundGlowBottom = Color(0x3826967D),
    navigationBar = Color(0xEB0A0D14),
    navigationUnselected = Color(0xFF7D8AA0),
    lyricActive = Color(0xFF7EE0C3),
    lyricInactive = Color(0xFF7D8AA0),
    stageGradientStart = Color(0xFF123B30),
    stageGradientMid = Color(0xFF0D1119),
    stageGradientEnd = Color(0xFF0B0F16),
    screenPadding = 18.dp,
    itemSpacing = 12.dp,
    cardPadding = 16.dp,
    chipSpacing = 8.dp,
    cardRadius = 20.dp,
    buttonRadius = 15.dp,
    miniPlayerRadius = 18.dp,
    titleSize = 20.sp,
    sectionTitleSize = 17.sp,
    itemTitleSize = 15.sp,
    bodySize = 14.sp,
    captionSize = 12.sp,
)

/** 原型白天：原型布局/光晕的浅色对应（推荐预设仍用黑夜原样）。 */
val PrototypeLightTokens = PrototypeTokens.copy(
    isDark = false,
    background = Color(0xFFF2F7F5),
    surface = Color(0xB8FFFFFF),
    card = Color(0xB8FFFFFF),
    onBackground = Color(0xFF14201C),
    onSurface = Color(0xFF14201C),
    onSurfaceMuted = Color(0xFF60736C),
    primary = Color(0xFF0B8F6E),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF3E6AE1),
    outline = Color(0x1A14201C),
    backgroundGlowTop = Color(0x2E406EBE),
    backgroundGlowBottom = Color(0x2E26967D),
    navigationBar = Color(0xEBFFFFFF),
    navigationUnselected = Color(0xFF71827B),
    lyricActive = Color(0xFF0B8F6E),
    lyricInactive = Color(0xFF93A69E),
    stageGradientStart = Color(0xFFD8F2E8),
    stageGradientMid = Color(0xFFF2F7F5),
    stageGradientEnd = Color(0xFFFFFFFF),
)

/** 歌词舞台白天：舞台大字/宽间距 + 浅色配色。 */
val StageLightTokens = StageTokens.copy(
    isDark = false,
    background = Color(0xFFF4F2FF),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1B1830),
    onSurface = Color(0xFF1B1830),
    onSurfaceMuted = Color(0xFF6B6785),
    primary = Color(0xFF6D5DF6),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF0E9BB5),
    outline = Color(0xFFDAD5F2),
    lyricActive = Color(0xFF6D5DF6),
    lyricInactive = Color(0xFFA49EC4),
    stageGradientStart = Color(0xFFE3DEFF),
    stageGradientMid = Color(0xFFF4F2FF),
    stageGradientEnd = Color(0xFFFFFFFF),
)

fun tokensFor(style: ThemeStyle, dark: Boolean): MusicFusionTokens =
    when (style) {
        ThemeStyle.CLASSIC -> if (dark) ClassicDarkTokens else ClassicTokens
        ThemeStyle.ROUNDED -> if (dark) RoundedDarkTokens else RoundedTokens
        ThemeStyle.PROTOTYPE ->
            if (dark) PrototypeTokens else PrototypeLightTokens
        ThemeStyle.STAGE -> if (dark) StageTokens else StageLightTokens
    }

/**
 * fix56：全屏覆盖页（搜索结果/详情/全部榜单）背景与主题层同口径
 * （底色+双光晕），避免实底盖住光晕、与顶部状态栏区色差突兀；
 * 同时保持不透明遮住下层发现页。
 */
fun Modifier.themeGlowBackground(tokens: MusicFusionTokens): Modifier =
    this.background(tokens.background).drawBehind {
        val radius = maxOf(size.width, size.height) * 1.15f
        if (tokens.backgroundGlowTop != Color.Transparent) drawRect(
            brush = Brush.radialGradient(
                colors = listOf(tokens.backgroundGlowTop, Color.Transparent),
                center = Offset(size.width * 0.85f, -size.height * 0.10f),
                radius = radius,
            ),
        )
        if (tokens.backgroundGlowBottom != Color.Transparent) drawRect(
            brush = Brush.radialGradient(
                colors = listOf(tokens.backgroundGlowBottom, Color.Transparent),
                center = Offset(-size.width * 0.10f, size.height * 1.10f),
                radius = radius,
            ),
        )
    }

/**
 * fix78 弹窗/菜单/底部弹层实底（不透明）：原型推荐 surface/card
 * 是半透明色（黑夜白 5.5%、白天白 72%），直接当 AlertDialog
 * 底色会透出底层页面文字看不清（新建歌单弹窗真机反馈）。
 * 弹窗底一律实色：原型黑夜照原型稿 #1B2436、白天纯白，
 * 其余风格把 card 合成到 background 上（本已实色则不变）。
 * 经 colorScheme 的 surfaceContainer* 槽位下发（见
 * [MusicFusionTheme]），AlertDialog/DropdownMenu/
 * ModalBottomSheet 默认底色全走实底，页面内半透明卡片不受影响。
 */
val MusicFusionTokens.dialogSurface: Color
    get() = when {
        style == ThemeStyle.PROTOTYPE && isDark -> Color(0xFF1B2436)
        style == ThemeStyle.PROTOTYPE -> Color(0xFFFFFFFF)
        else -> card.compositeOver(background)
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
    mode: ThemeMode = ThemeMode.LIGHT,
    /** 自定义主题强调色（ARGB），null = 用风格默认强调色。 */
    customAccent: Long? = null,
    /** 全屏页绘制主题背景（含原型双光晕）；弹层包裹时关闭避免占满屏。 */
    drawBackground: Boolean = false,
    /** fix249 封面取色全局跟随：非空时全界面渐变/表面色同色相派生。 */
    coverPalette: CoverPalette? = null,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val baseTokens = tokensFor(style, dark)
    val accentTokens = customAccent?.let { argb ->
        val accent = Color(argb)
        baseTokens.copy(primary = accent, lyricActive = accent)
    } ?: baseTokens
    // fix249 封面取色全局跟随：单色相驱动三段渐变+光晕，
    // surface/card/底栏同色相派生（半透明卡片保留原 alpha），
    // 切歌 700ms 颜色交叉淡入不跳变；无取色回落原令牌。
    val immersive = coverPalette?.let {
        immersivePaletteFrom(it.dominant, dark)
    }
    val animSpec = tween<Color>(700)
    val bgTop by animateColorAsState(
        immersive?.top ?: accentTokens.background, animSpec,
        label = "coverBgTop")
    val bgMid by animateColorAsState(
        immersive?.mid ?: accentTokens.background, animSpec,
        label = "coverBgMid")
    val bgBottom by animateColorAsState(
        immersive?.bottom ?: accentTokens.background, animSpec,
        label = "coverBgBottom")
    val glow by animateColorAsState(
        immersive?.glow?.copy(alpha = if (dark)
                COVER_GLOW_ALPHA_DARK else COVER_GLOW_ALPHA_LIGHT)
            ?: accentTokens.backgroundGlowTop, animSpec,
        label = "coverGlow")
    val surfaceColor by animateColorAsState(
        immersive?.surface?.let {
            if (accentTokens.surface.alpha < 1f)
                it.copy(alpha = accentTokens.surface.alpha) else it
        } ?: accentTokens.surface, animSpec, label = "coverSurface")
    val cardColor by animateColorAsState(
        immersive?.card?.let {
            if (accentTokens.card.alpha < 1f)
                it.copy(alpha = accentTokens.card.alpha) else it
        } ?: accentTokens.card, animSpec, label = "coverCard")
    val navColor by animateColorAsState(
        immersive?.navigationBar
            ?: accentTokens.navigationBar ?: accentTokens.surface,
        animSpec, label = "coverNav")
    // fix250 前景互补高对比随背景一同 700ms 交叉淡入；
    // 自定义强调色保留色相、对比度不足时自动调明度
    val primaryColor by animateColorAsState(
        immersive?.let {
            if (customAccent != null) ensureContrastAgainst(
                accentTokens.primary, it.textBackgrounds,
                dark, 4.5f)
            else it.primary
        } ?: accentTokens.primary, animSpec, label = "coverPrimary")
    val secondaryColor by animateColorAsState(
        immersive?.secondary ?: accentTokens.secondary,
        animSpec, label = "coverSecondary")
    val lyricActiveColor by animateColorAsState(
        immersive?.let {
            if (customAccent != null) ensureContrastAgainst(
                accentTokens.lyricActive, it.textBackgrounds,
                dark, 4.5f)
            else it.lyricActive
        } ?: accentTokens.lyricActive, animSpec,
        label = "coverLyricActive")
    val lyricInactiveColor by animateColorAsState(
        immersive?.lyricInactive ?: accentTokens.lyricInactive,
        animSpec, label = "coverLyricInactive")
    val mutedColor by animateColorAsState(
        immersive?.muted ?: accentTokens.onSurfaceMuted,
        animSpec, label = "coverMuted")
    val tokens = if (immersive == null) accentTokens
    else accentTokens.copy(
        background = bgMid,
        surface = surfaceColor,
        card = cardColor,
        backgroundGlowTop = glow,
        backgroundGlowBottom = glow.copy(alpha = glow.alpha * 0.7f),
        navigationBar = navColor,
        stageGradientStart = bgTop,
        stageGradientMid = bgMid,
        stageGradientEnd = bgBottom,
        primary = primaryColor,
        secondary = secondaryColor,
        lyricActive = lyricActiveColor,
        lyricInactive = lyricInactiveColor,
        onSurfaceMuted = mutedColor,
        navigationUnselected = mutedColor,
    )
    // fix256 小修 设置胶囊细分边界：Material outline 改前景色
    // 38% 细描边（原型 outline 仅 9% 白，设置胶囊边界几乎
    // 看不见），outlineVariant 22% 作分隔线；随明暗自动反差
    val chipOutline = tokens.onBackground.copy(alpha = 0.38f)
    val dividerOutline = tokens.onBackground.copy(alpha = 0.22f)
    val colorScheme = if (tokens.isDark) {
        darkColorScheme(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            secondary = tokens.secondary,
            background = tokens.background,
            onBackground = tokens.onBackground,
            surface = tokens.surface,
            onSurface = tokens.onSurface,
            onSurfaceVariant = tokens.onSurfaceMuted,
            outline = chipOutline,
            // fix56 全面统一：补全 Material 槽位，搜索框/chips/弹窗/
            // 开关/菜单等默认组件不再回落 Material 紫灰默认色，
            // 与六菜单页 tokens 同色（搜索/详情/设置子页一致）。
            primaryContainer = tokens.card,
            onPrimaryContainer = tokens.primary,
            secondaryContainer = tokens.card,
            onSecondaryContainer = tokens.primary,
            tertiary = tokens.secondary,
            onTertiary = tokens.onPrimary,
            tertiaryContainer = tokens.card,
            onTertiaryContainer = tokens.secondary,
            surfaceVariant = tokens.card,
            surfaceTint = Color.Transparent,
            inverseSurface = tokens.onBackground,
            inverseOnSurface = tokens.background,
            inversePrimary = tokens.primary,
            outlineVariant = dividerOutline,
            scrim = Color.Black,
            surfaceBright = tokens.dialogSurface,
            surfaceDim = tokens.background,
            surfaceContainerLowest = tokens.background,
            surfaceContainerLow = tokens.dialogSurface,
            surfaceContainer = tokens.dialogSurface,
            surfaceContainerHigh = tokens.dialogSurface,
            surfaceContainerHighest = tokens.dialogSurface,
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
            onSurfaceVariant = tokens.onSurfaceMuted,
            outline = chipOutline,
            // fix56 全面统一：补全 Material 槽位，搜索框/chips/弹窗/
            // 开关/菜单等默认组件不再回落 Material 紫灰默认色，
            // 与六菜单页 tokens 同色（搜索/详情/设置子页一致）。
            primaryContainer = tokens.card,
            onPrimaryContainer = tokens.primary,
            secondaryContainer = tokens.card,
            onSecondaryContainer = tokens.primary,
            tertiary = tokens.secondary,
            onTertiary = tokens.onPrimary,
            tertiaryContainer = tokens.card,
            onTertiaryContainer = tokens.secondary,
            surfaceVariant = tokens.card,
            surfaceTint = Color.Transparent,
            inverseSurface = tokens.onBackground,
            inverseOnSurface = tokens.background,
            inversePrimary = tokens.primary,
            outlineVariant = dividerOutline,
            scrim = Color.Black,
            surfaceBright = tokens.dialogSurface,
            surfaceDim = tokens.background,
            surfaceContainerLowest = tokens.background,
            surfaceContainerLow = tokens.dialogSurface,
            surfaceContainer = tokens.dialogSurface,
            surfaceContainerHigh = tokens.dialogSurface,
            surfaceContainerHighest = tokens.dialogSurface,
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
        // 背景由主题层绘制、页面 Surface/Scaffold 透明时，
        // 默认文字色仍跟主题，避免黑夜下回落黑色
        LocalContentColor provides tokens.onBackground,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
        ) {
            if (drawBackground) {
                Box(
                    modifier = Modifier.fillMaxSize()
                        .background(
                            if (immersive != null) Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to bgTop, 0.45f to bgMid,
                                    1f to bgBottom,
                                ),
                            ) else Brush.verticalGradient(
                                listOf(tokens.background,
                                    tokens.background)),
                        ),
                ) {
                    if (tokens.backgroundGlowTop != Color.Transparent ||
                        tokens.backgroundGlowBottom != Color.Transparent
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val radius = maxOf(size.width, size.height) * 1.15f
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        tokens.backgroundGlowTop,
                                        Color.Transparent,
                                    ),
                                    center = Offset(
                                        size.width * 0.85f,
                                        -size.height * 0.10f,
                                    ),
                                    radius = radius,
                                ),
                            )
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        tokens.backgroundGlowBottom,
                                        Color.Transparent,
                                    ),
                                    center = Offset(
                                        -size.width * 0.10f,
                                        size.height * 1.10f,
                                    ),
                                    radius = radius,
                                ),
                            )
                        }
                    }
                    content()
                }
            } else {
                content()
            }
        }
    }
}

/**
 * fix252 全自动主题预设（排主题列表第一/第二）：
 * 选中态由封面跟随两开关派生、不新增存储——全局+播放页都开
 * = 全自动搭配；全局关+播放页开 = 仅播放页自动（其他页面
 * 其余组合两项都不选。fix256 自动预设独立不绑原型：
 * 点选只切跟随开关，基底主题保持当前选定，不强制原型推荐。
 */
enum class CoverThemePreset(
    val label: String,
    val description: String,
    val followGlobal: Boolean,
    val followPlayer: Boolean,
) {
    AUTO_ALL("全自动搭配", "全部页面随封面变色", true, true),
    AUTO_PLAYER_ONLY(
        "仅播放页自动", "播放页随封面 · 其他页保持当前主题",
        false, true,
    ),
    ;

    /** 当前两开关下本预设是否选中（派生，不落盘）。 */
    fun isSelected(followGlobal: Boolean, followPlayer: Boolean): Boolean =
        this.followGlobal == followGlobal &&
            this.followPlayer == followPlayer

    companion object {
        /** 自动预设卡预览底色（仅预览，不绑基底主题）。 */
        val BASE_STYLE = ThemeStyle.PROTOTYPE
        val BASE_MODE = ThemeMode.DARK
    }
}

/**
 * 主题设置快照：全局风格 + 播放页独立风格。
 * fix252 新装默认原型推荐深色 + 两跟随开 = 全自动搭配
 * （向导默认选中与实际基底一致）；已存键 load 时优先，
 * 不强改已存选择。
 */
data class ThemeSettings(
    val themeStyle: ThemeStyle = ThemeStyle.PROTOTYPE,
    val playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** 自定义主题强调色 ARGB，null = 未启用自定义。 */
    val customAccent: Long? = null,
    /** fix250 封面取色跟随全局页面（发现/我的/设置等），默认开。 */
    val coverFollowGlobal: Boolean = true,
    /** fix250 封面取色跟随播放详情局部页面，默认开，与全局独立。 */
    val coverFollowPlayer: Boolean = true,
    /** fix258 切换主题生效范围：默认成套搭配，可切只换颜色。 */
    val themeApplyScope:
        com.musicfusion.app.settings.ThemeApplyScope =
        com.musicfusion.app.settings.ThemeApplyScope.FULL,
    /** fix258 我的主题整套快照（保存为我的主题存整套）。 */
    val myThemeBundle:
        com.musicfusion.app.settings.ThemeBundleSnapshot? = null,
)

/**
 * 主题持久化：app_settings 两键（theme.style / theme.player_style，
 * 存枚举 name）。启动异步恢复（恢复前先以新装默认原型推荐
 * 深色全自动渲染，避免阻塞首帧）；切换先乐观更新
 * StateFlow 再落盘，UI 即时换肤。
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
        // fix252 无已存键（新装）默认原型推荐；有已存键原样恢复
        val themeStyle = dao.get(KEY_THEME_STYLE)
            ?.let { name -> ThemeStyle.entries.firstOrNull { it.name == name } }
            ?: ThemeStyle.PROTOTYPE
        val playerStyle = dao.get(KEY_PLAYER_STYLE)
            ?.let { name -> PlayerStyle.entries.firstOrNull { it.name == name } }
            ?: PlayerStyle.FOLLOW_GLOBAL
        // fix252 无已存键（新装）默认深色；有已存键原样恢复
        val themeMode = dao.get(KEY_THEME_MODE)
            ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
            ?: ThemeMode.DARK
        val customAccent = dao.get(KEY_CUSTOM_ACCENT)?.toLongOrNull()
        // fix250 两开关默认开：只有明确存了 "false" 才关，
        // 老用户无此键保持 fix249 全跟随观感
        val coverFollowGlobal =
            dao.get(KEY_COVER_FOLLOW_GLOBAL) != "false"
        val coverFollowPlayer =
            dao.get(KEY_COVER_FOLLOW_PLAYER) != "false"
        val themeApplyScope =
            com.musicfusion.app.settings.ThemeApplyScope.entries
                .firstOrNull { it.name == dao.get(KEY_APPLY_SCOPE) }
                ?: com.musicfusion.app.settings.ThemeApplyScope.FULL
        val myThemeBundle =
            com.musicfusion.app.settings.ThemeBundleSnapshot
                .decode(dao.get(KEY_MY_THEME_BUNDLE))
        if (!userChanged) _state.value = ThemeSettings(
            themeStyle, playerStyle, themeMode, customAccent,
            coverFollowGlobal, coverFollowPlayer,
            themeApplyScope, myThemeBundle)
    }

    fun setThemeStyle(style: ThemeStyle) {
        userChanged = true
        _state.update { it.copy(themeStyle = style) }
        scope.launch { runCatching { dao.put(AppSettingRow(KEY_THEME_STYLE, style.name)) } }
    }

    fun setThemeMode(mode: ThemeMode) {
        userChanged = true
        _state.update { it.copy(themeMode = mode) }
        scope.launch { runCatching { dao.put(AppSettingRow(KEY_THEME_MODE, mode.name)) } }
    }

    /** 自定义主题：选强调色即保存启用，传 null 恢复默认强调色。 */
    fun setCustomAccent(argb: Long?) {
        userChanged = true
        _state.update { it.copy(customAccent = argb) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_CUSTOM_ACCENT, argb?.toString() ?: ""))
            }
        }
    }

    fun setPlayerStyle(style: PlayerStyle) {
        userChanged = true
        _state.update { it.copy(playerStyle = style) }
        scope.launch { runCatching { dao.put(AppSettingRow(KEY_PLAYER_STYLE, style.name)) } }
    }

    /** fix250 全局页面封面跟随开关（与播放页局部独立）。 */
    fun setCoverFollowGlobal(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(coverFollowGlobal = enabled) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(
                    KEY_COVER_FOLLOW_GLOBAL, enabled.toString()))
            }
        }
    }

    /** fix250 播放详情局部封面跟随开关（与全局独立）。 */
    fun setCoverFollowPlayer(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(coverFollowPlayer = enabled) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(
                    KEY_COVER_FOLLOW_PLAYER, enabled.toString()))
            }
        }
    }

    /** fix258 切换主题生效范围（成套搭配/只换颜色）。 */
    fun setThemeApplyScope(
        applyScope: com.musicfusion.app.settings.ThemeApplyScope,
    ) {
        userChanged = true
        _state.update { it.copy(themeApplyScope = applyScope) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_APPLY_SCOPE, applyScope.name))
            }
        }
    }

    /** fix258 保存为我的主题：整套快照落盘。 */
    fun setMyThemeBundle(
        bundle: com.musicfusion.app.settings.ThemeBundleSnapshot?,
    ) {
        userChanged = true
        _state.update { it.copy(myThemeBundle = bundle) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(
                    KEY_MY_THEME_BUNDLE, bundle?.encode() ?: ""))
            }
        }
    }

    companion object {
        const val KEY_APPLY_SCOPE = "theme.apply_scope"
        const val KEY_MY_THEME_BUNDLE = "theme.my_bundle"
        const val KEY_THEME_STYLE = "theme.style"
        const val KEY_PLAYER_STYLE = "theme.player_style"
        const val KEY_THEME_MODE = "theme.mode"
        const val KEY_CUSTOM_ACCENT = "theme.custom_accent"
        const val KEY_COVER_FOLLOW_GLOBAL =
            "theme.cover_follow_global"
        const val KEY_COVER_FOLLOW_PLAYER =
            "theme.cover_follow_player"
    }
}
