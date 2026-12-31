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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.sync.NasConnectionState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * fix179 写歌模块骨架（原型 03-write-song）：词曲列表/新建编辑
 * 本地草稿存 app_settings（停用模块不删数据），AI 写歌先占位
 * 明示（Suno 不开发），导入曲谱占位明示不冒充可用。
 */
data class SongDraft(
    val id: String,
    val title: String,
    val lyrics: String,
    val chords: String,
)

private const val DRAFTS_KEY = "writesong.drafts"

fun parseSongDrafts(raw: String?): List<SongDraft> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SongDraft(
                id = o.optString("id"),
                title = o.optString("title"),
                lyrics = o.optString("lyrics"),
                chords = o.optString("chords"),
            )
        }.filter { it.id.isNotBlank() }
    }.getOrDefault(emptyList())
}

fun encodeSongDrafts(drafts: List<SongDraft>): String {
    val arr = JSONArray()
    drafts.forEach { d ->
        arr.put(JSONObject().apply {
            put("id", d.id)
            put("title", d.title)
            put("lyrics", d.lyrics)
            put("chords", d.chords)
        })
    }
    return arr.toString()
}

@Composable
fun WriteSongScreen(
    nasState: NasConnectionState,
    onNasStatusClick: () -> Unit,
    settingsDao: AppSettingDao,
) {
    val tokens = LocalMusicFusionTokens.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var draftsJson by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editTitle by rememberSaveable { mutableStateOf("") }
    var editLyrics by rememberSaveable { mutableStateOf("") }
    var editChords by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        draftsJson = runCatching { settingsDao.get(DRAFTS_KEY) }
            .getOrNull() ?: ""
    }
    val drafts = parseSongDrafts(draftsJson)
    val shown = drafts.filter {
        query.isBlank() || it.title.contains(query.trim(), true) ||
            it.lyrics.contains(query.trim(), true)
    }
    fun save(next: List<SongDraft>) {
        val encoded = encodeSongDrafts(next)
        draftsJson = encoded
        scope.launch {
            runCatching {
                settingsDao.put(AppSettingRow(DRAFTS_KEY, encoded))
            }
        }
    }
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    Column(
        modifier = Modifier.fillMaxSize()
            .padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        // fix260 页眉固定不滚，搜索栏与内容整页滚
        PageHeader(
            nasState = nasState,
            onNasStatusClick = onNasStatusClick,
            title = "写歌",
            subtitle = "自己写歌 · 词曲管理",
            includeSearch = false,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            item(key = "write-search") {
                Column {
                PageSearchBar(
                    searchPlaceholder = "搜索我的词曲",
                    searchValue = query,
                    onSearchValueChange = { query = it },
                )
                // fix207 邀请伙伴一起创作（用户定版）：协同房间随
                // v0.9 写歌做全（多人编辑词曲和弦、修改记录回退、
                // 查看/编辑权限、离线合并冲突保留两版，成品分享
                // 另入口）；现预留邀请入口，系统分享邀请文案，
                // 链接待协同上线后生成，不假装已进房。
                val inviteContext = androidx.compose.ui.platform
                    .LocalContext.current
                androidx.compose.material3.TextButton(onClick = {
                    val text = "邀请你一起创作——五音不全写歌" +
                        "\n（协同创作链接待 v0.9 上线后生成）"
                    val intent = android.content.Intent(
                        android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, text)
                    }
                    runCatching {
                        inviteContext.startActivity(
                            android.content.Intent.createChooser(
                                intent, "邀请伙伴一起创作"))
                    }
                }) {
                    androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(com.musicfusion.app.R.drawable.ic_share), contentDescription = null, modifier = androidx.compose.ui.Modifier.size(18.dp))
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(6.dp))
                    androidx.compose.material3.Text(
                        "邀请伙伴一起创作 ›",
                        fontSize = tokens.bodySize)
                }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            "我的词曲",
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${drafts.size} 首草稿 · 本地保存，" +
                                "停用写歌模块不删数据",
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
            items(shown, key = { it.id }) { draft ->
                Card(
                    onClick = {
                        editingId = draft.id
                        editTitle = draft.title
                        editLyrics = draft.lyrics
                        editChords = draft.chords
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            draft.title.ifBlank { "未命名草稿" },
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            draft.lyrics.lineSequence()
                                .firstOrNull { it.isNotBlank() }
                                ?: "还没写歌词，点开继续写",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                            maxLines = 1,
                        )
                        if (draft.chords.isNotBlank()) {
                            Text(
                                "和弦：${draft.chords}",
                                fontSize = tokens.captionSize,
                                color = tokens.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            item {
                Card(
                    onClick = {
                        editingId = "new"
                        editTitle = ""
                        editLyrics = ""
                        editChords = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            "自己写歌",
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "写词 · 谱曲 · 和弦编配",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
            item {
                Card(
                    onClick = {
                        notice = "AI 写歌先不做：本期只做词曲管理，" +
                            "Suno 不开发，后续方案确认后再接。"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            "AI 写歌",
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "生成歌词/旋律（方案待拍板）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
            item {
                Card(
                    onClick = {
                        notice = "导入曲谱入口已预留：从演奏曲谱" +
                            "继续创作后续批次补齐，暂不能导入。"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            "导入曲谱",
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "从演奏曲谱继续创作",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
        }
    }
    if (editingId != null) {
        AlertDialog(
            onDismissRequest = { editingId = null },
            title = {
                Text(if (editingId == "new") "新建词曲" else "编辑词曲")
            },
            text = {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("歌名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editLyrics,
                        onValueChange = { editLyrics = it },
                        label = { Text("歌词") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editChords,
                        onValueChange = { editChords = it },
                        label = { Text("和弦编配（如 C-G-Am-F）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val draft = SongDraft(
                        id = if (editingId == "new") {
                            "draft-${System.currentTimeMillis()}"
                        } else editingId ?: "",
                        title = editTitle.trim(),
                        lyrics = editLyrics,
                        chords = editChords.trim(),
                    )
                    save(
                        if (editingId == "new") listOf(draft) + drafts
                        else drafts.map {
                            if (it.id == draft.id) draft else it
                        },
                    )
                    editingId = null
                    notice = "已保存「${draft.title.ifBlank { "未命名草稿" }}」"
                }) { Text("保存") }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (editingId != "new") {
                        TextButton(onClick = {
                            save(drafts.filter { it.id != editingId })
                            editingId = null
                            notice = "已删除草稿"
                        }) { Text("删除") }
                    }
                    TextButton(onClick = { editingId = null }) {
                        Text("取消")
                    }
                }
            },
        )
    }
}
