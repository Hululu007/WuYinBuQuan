package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.sync.NasConnectionState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * fix124 演奏页主骨架（原型演奏页，用户 2026-12-26 定）：
 * 底部菜单「演奏」，民族/西洋分类，六乐器钢琴/吉他/尤克里里/
 * 架子鼓/古筝/二胡，乐器名搜索匹配，每件乐器带练谱入口。
 * 本批只做骨架：虚拟演奏与曲谱跟弹开发中，点按明示不冒充可用；
 * Suno 不开发（页内明示，不接入 AI 生成）。
 */
enum class InstrumentCategory(val label: String) {
    FOLK("民族"),
    WESTERN("西洋"),
}

data class PerformanceInstrument(
    val name: String,
    val category: InstrumentCategory,
    /** 搜索别名（英文名/俗称），乐器名搜索一并匹配。 */
    val aliases: List<String>,
    val description: String,
)

val PERFORMANCE_INSTRUMENTS: List<PerformanceInstrument> = listOf(
    PerformanceInstrument(
        "钢琴", InstrumentCategory.WESTERN,
        listOf("piano", "键盘"), "键盘演奏与跟弹练习",
    ),
    PerformanceInstrument(
        "吉他", InstrumentCategory.WESTERN,
        listOf("guitar", "六弦琴"), "和弦扫弦与指弹练习",
    ),
    PerformanceInstrument(
        "尤克里里", InstrumentCategory.WESTERN,
        listOf("ukulele", "小吉他", "乌克丽丽"), "四弦弹唱练习",
    ),
    PerformanceInstrument(
        "架子鼓", InstrumentCategory.WESTERN,
        listOf("drums", "爵士鼓", "鼓"), "节奏打击练习",
    ),
    PerformanceInstrument(
        "古筝", InstrumentCategory.FOLK,
        listOf("guzheng", "筝"), "民族弹拨演奏与练谱",
    ),
    PerformanceInstrument(
        "二胡", InstrumentCategory.FOLK,
        listOf("erhu", "胡琴"), "民族拉弦演奏与练谱",
    ),
)

/**
 * 乐器过滤（纯逻辑，单测覆盖）：分类 null = 全部；
 * 搜索词按乐器名与别名包含匹配，空词不过滤。
 */
fun filterInstruments(
    query: String,
    category: InstrumentCategory?,
): List<PerformanceInstrument> {
    val q = query.trim().lowercase()
    return PERFORMANCE_INSTRUMENTS.filter { instrument ->
        (category == null || instrument.category == category) &&
            (q.isEmpty() || instrument.name.lowercase().contains(q) ||
                instrument.aliases.any { it.lowercase().contains(q) })
    }
}

@Composable
fun PerformanceScreen(
    nasState: NasConnectionState,
    onNasStatusClick: () -> Unit,
    /** fix152 搜索结果带入的曲名（骨架明示，不冒充已可跟弹）。 */
    seedTrackTitle: String? = null,
) {
    val tokens = LocalMusicFusionTokens.current
    var query by rememberSaveable { mutableStateOf("") }
    // 分类筛选：全部 / 民族 / 西洋（null = 全部）
    var categoryName by rememberSaveable { mutableStateOf("") }
    val category = InstrumentCategory.entries
        .firstOrNull { it.name == categoryName }
    val instruments = filterInstruments(query, category)
    // 骨架明示：点演奏/练谱不静默、不冒充已可用
    var notice by rememberSaveable(seedTrackTitle) {
        mutableStateOf(seedTrackTitle?.let {
            "已带入「$it」：选乐器练谱，曲谱与跟弹练习开发中。"
        })
    }
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    // fix259 整页滚动：页眉/搜索/分类行作首项一起滚走
    androidx.compose.foundation.layout.Column(
        modifier = Modifier.fillMaxSize()
            .padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(bottom = tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
            item(key = "performance-header") {
                Column {
                    PageHeader(
                        nasState = nasState,
                        onNasStatusClick = onNasStatusClick,
                        title = "演奏",
                        subtitle = "乐器演奏 · 练谱",
                        searchPlaceholder = "搜索乐器名，如钢琴 / 古筝",
                        searchValue = query,
                        onSearchValueChange = { query = it },
                    )
                    // fix207 邀请好友一起演奏（用户定版）：系统分享
                    // 邀请文案；合奏房间未全，链接/二维码占位明示，
                    // 不假装已进房。
                    val inviteContext = androidx.compose.ui.platform
                        .LocalContext.current
                    TextButton(onClick = {
                        val text = "邀请你一起演奏——五音不全演奏" +
                            (seedTrackTitle?.let { "《$it》" } ?: "") +
                            "\n（合奏房间链接待房间功能上线后生成）"
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, text)
                        }
                runCatching {
                    inviteContext.startActivity(
                        android.content.Intent.createChooser(
                            intent, "邀请好友一起演奏"))
                }
            }) {
                androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(com.musicfusion.app.R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
                Text("邀请好友一起演奏 ›",
                    fontSize = tokens.bodySize)
            }
            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = category == null,
                    onClick = { categoryName = "" },
                    label = { Text("全部") },
                )
                InstrumentCategory.entries.forEach { item ->
                    FilterChip(
                        selected = category == item,
                        onClick = { categoryName = item.name },
                        label = { Text(item.label) },
                    )
                }
                Text(
                    "共 ${instruments.size} 件乐器",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
                }
            }
        notice?.let { text ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Text(
                        text,
                        modifier = Modifier.padding(tokens.cardPadding),
                        fontSize = tokens.bodySize,
                        color = tokens.onSurface,
                    )
                }
            }
        }
        if (instruments.isEmpty()) {
            item {
                Text(
                    "没有匹配「${query.trim()}」的乐器，" +
                        "换个乐器名试试（钢琴/吉他/尤克里里/" +
                        "架子鼓/古筝/二胡）。",
                    fontSize = tokens.bodySize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        items(instruments, key = { it.name }) { instrument ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(tokens.cardPadding),
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.chipSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                instrument.name,
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                instrument.category.label,
                                fontSize = tokens.captionSize,
                                color = tokens.primary,
                            )
                        }
                        Text(
                            instrument.description,
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    TextButton(onClick = {
                        notice = "「${instrument.name}」练谱入口已预留：" +
                            "曲谱与跟弹练习开发中，暂不能打开。"
                    }) { Text("练谱") }
                    TextButton(onClick = {
                        notice = "「${instrument.name}」虚拟演奏开发中：" +
                            "本页先上骨架，演奏界面后续批次补齐。"
                    }) { Text("开始演奏") }
                }
            }
        }
        item {
            Text(
                "AI 创作（Suno）不开发：本页只做乐器演奏与练谱，" +
                    "不接入 Suno 生成。",
                fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
            )
        }
    }
    }
}
