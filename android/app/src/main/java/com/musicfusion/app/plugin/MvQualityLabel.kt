package com.musicfusion.app.plugin

/**
 * fix250 小修 MV 画质详细标注：显示实际分辨率（1080P 等），
 * 不用笼统「高清」。只做显示映射，原始档位值仍回传插件
 * 取链不改（改值会让插件认不出档位）。明确宽高优先，
 * 其次标签内数字/尺寸，最后平台惯用档名映射；认不出的
 * 原样保留不编造分辨率。
 */
fun mvQualityDisplayLabel(
    raw: String?,
    width: Int? = null,
    height: Int? = null,
): String {
    val label = raw?.trim().orEmpty()
    if (height != null && height > 0) {
        return if (width != null && width > 0) {
            "${height}P（${width}×${height}）"
        } else "${height}P"
    }
    if (label.isBlank()) return label
    // 1920x1080 / 1920×1080 尺寸式
    Regex("""(\d{3,4})\s*[x×*]\s*(\d{3,4})""")
        .find(label)?.let { m ->
            return "${m.groupValues[2]}P" +
                "（${m.groupValues[1]}×${m.groupValues[2]}）"
        }
    // 1080p / 720P / 纯数字档（网易云 br 档 1080/720/480）
    Regex("""(?i)\b(2160|1440|1080|720|480|360|240)\s*p?\b""")
        .find(label)?.let { return "${it.groupValues[1]}P" }
    val lower = label.lowercase()
    return when {
        "4k" in lower || "uhd" in lower -> "2160P（4K）"
        "2k" in lower -> "1440P（2K）"
        "fhd" in lower || "fullhd" in lower ||
            "全高清" in label || "超高清" in label -> "1080P"
        // 平台惯用档名（网易云/QQ 口径）：超清1080/高清720/
        // 标清480/流畅240；无明确数字时按此标注
        "超清" in label -> "1080P"
        "高清" in label || lower == "hd" -> "720P"
        "标清" in label || lower == "sd" -> "480P"
        "流畅" in label || lower == "ld" -> "360P"
        else -> label
    }
}

/**
 * fix251 画质胶囊简化描述：按钮只显精简档名（超清/高清/
 * 标清/流畅），下拉选项与来源行显具体分辨率
 * （mvQualityDisplayLabel）。按详细标注反推档名，
 * 认不出的保留原样不编造。
 */
fun mvQualityShortLabel(raw: String?): String {
    val label = raw?.trim().orEmpty()
    if (label.isBlank()) return label
    val detailed = mvQualityDisplayLabel(label)
    val height = Regex("""(\d{3,4})P""").find(detailed)
        ?.groupValues?.get(1)?.toIntOrNull()
    return when {
        height != null && height >= 1080 -> "超清"
        height != null && height >= 720 -> "高清"
        height != null && height >= 480 -> "标清"
        height != null -> "流畅"
        else -> label
    }
}

/**
 * fix255 画质下拉全列（用户定版）：标准档全列出来，
 * 插件实际提供的档可点选，当前档明亮定位标注，
 * 不提供的档灰色不可选——不再单档灰色点了没反应。
 * 插件实际档认不出标准高度时原样追加在列尾可点选，
 * 不编造分辨率、不丢档。
 */
data class MvQualityOption(
    /** 回传插件的原始档位值；不可用档为 null。 */
    val raw: String?,
    /** 显示文案（具体分辨率）。 */
    val label: String,
    val available: Boolean,
    val current: Boolean,
)

/** 标准画质档（高→低），下拉全列口径。 */
val MV_QUALITY_STANDARD_HEIGHTS =
    listOf(2160, 1440, 1080, 720, 480, 360)

private fun mvQualityHeight(raw: String?): Int? {
    val detailed = mvQualityDisplayLabel(raw)
    return Regex("""(\d{3,4})P""").find(detailed)
        ?.groupValues?.get(1)?.toIntOrNull()
}

fun mvQualityOptions(
    qualities: List<String>,
    currentQuality: String?,
    labelOf: (String) -> String = { mvQualityDisplayLabel(it) },
): List<MvQualityOption> {
    val byHeight = mutableMapOf<Int, String>()
    val extras = mutableListOf<String>()
    for (raw in qualities) {
        val height = mvQualityHeight(raw)
        if (height != null && height in MV_QUALITY_STANDARD_HEIGHTS) {
            // 同高度多档保留首个（当前档优先占位）
            if (raw == currentQuality || height !in byHeight) {
                byHeight[height] = raw
            }
        } else if (raw !in extras) {
            extras += raw
        }
    }
    val options = MV_QUALITY_STANDARD_HEIGHTS.map { height ->
        val raw = byHeight[height]
        MvQualityOption(
            raw = raw,
            label = raw?.let(labelOf) ?: "${height}P",
            available = raw != null,
            current = raw != null && raw == currentQuality,
        )
    }.toMutableList()
    // 当前档不在 qualities 列表时也明亮定位（实际播放档）
    if (currentQuality != null &&
        options.none { it.current } &&
        currentQuality !in extras
    ) {
        val height = mvQualityHeight(currentQuality)
        val idx = options.indexOfFirst {
            mvQualityHeight(it.label) == height
        }
        if (height != null && idx >= 0) {
            options[idx] = MvQualityOption(
                raw = currentQuality,
                label = labelOf(currentQuality),
                available = true,
                current = true,
            )
        } else {
            extras += currentQuality
        }
    }
    for (raw in extras) {
        options += MvQualityOption(
            raw = raw,
            label = labelOf(raw),
            available = true,
            current = raw == currentQuality,
        )
    }
    return options
}
