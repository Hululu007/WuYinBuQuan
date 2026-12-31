package com.musicfusion.app.library

import java.net.URLDecoder

/**
 * fix259 本地文件规范键（纯逻辑）：同一文件经下载入库
 * （content Uri/公共路径）、MediaStore 扫描（content Uri）、
 * 目录直扫（绝对路径）、SAF 扫描（document Uri）四路进来
 * locator 形态各异，规范化成同一键去重合并，不再同文件
 * 两条记录（例《画中仙》文件名标题+解析歌名两条）。
 */
object LocalFileKey {

    /**
     * 规范键：优先真实路径（dataPath 为 MediaStore DATA 列
     * 解析结果）；locator 本身是路径/document id 时展开；
     * 纯 content Uri 无路径时回落 Uri 本身（同 Uri 仍可去重）。
     */
    fun canonical(locator: String, dataPath: String? = null): String {
        val path = dataPath?.takeIf { it.isNotBlank() }
            ?.let { normalizePath(it) }
        if (path != null) return "path:$path"
        val decoded = runCatching {
            URLDecoder.decode(locator, "UTF-8")
        }.getOrDefault(locator)
        // SAF document id：primary:Download/五音不全/x.mp3
        // tree Uri 含两段 primary:（tree 根+document），取最后一段
        val docIdx = decoded.lastIndexOf("primary:")
        if (docIdx >= 0) {
            val rel = decoded.substring(docIdx + "primary:".length)
                .substringBefore('?')
            return "path:" + normalizePath("/storage/emulated/0/$rel")
        }
        // 绝对路径（含 file:// 头）
        val noScheme = decoded.removePrefix("file://")
        if (noScheme.startsWith("/")) {
            return "path:" + normalizePath(noScheme.substringBefore('?'))
        }
        // 路径片段埋在 Uri 里（如 .../Download/五音不全/x.mp3）
        val storageIdx = decoded.indexOf("/storage/")
        if (storageIdx >= 0) {
            return "path:" + normalizePath(
                decoded.substring(storageIdx).substringBefore('?'))
        }
        return "uri:$decoded"
    }

    /** 次级键：同文件名+同大小视为同文件（路径形态实在对不上时兜底）。 */
    fun nameSizeKey(locator: String, sizeBytes: Long?): String? {
        if (sizeBytes == null || sizeBytes <= 0) return null
        val name = fileName(locator) ?: return null
        return "name:$name:$sizeBytes"
    }

    /**
     * fix259 小修 并集分组：规范键相同或次级键（同文件名+同大小）
     * 相同任一命中即同组，传递闭包合并（A 规范键=B、B 次级键=C
     * 则三者同组），与 ingest 的 findByFileKey 双键口径一致。
     * 覆盖 content Uri 无 DATA 路径、规范键与扫描 path 对不上，
     * 只能靠文件名+大小认出是同一文件的存量重复（《画中仙》案例）。
     * 只返回成员数 >1 的组，组内保持输入顺序。
     */
    fun <T> duplicateGroups(
        items: List<T>,
        canonicalKey: (T) -> String,
        nameSizeKey: (T) -> String?,
    ): List<List<T>> {
        if (items.size < 2) return emptyList()
        val parent = IntArray(items.size) { it }
        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) root = parent[root]
            var cur = x
            while (parent[cur] != root) {
                val next = parent[cur]
                parent[cur] = root
                cur = next
            }
            return root
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
        val firstByKey = HashMap<String, Int>()
        items.forEachIndexed { index, item ->
            for (key in listOfNotNull(
                "c:" + canonicalKey(item),
                nameSizeKey(item)?.let { "n:$it" },
            )) {
                val first = firstByKey[key]
                if (first == null) firstByKey[key] = index
                else union(first, index)
            }
        }
        return items.indices.groupBy { find(it) }.values
            .filter { it.size > 1 }
            .map { indices -> indices.map { items[it] } }
    }

    fun fileName(locator: String): String? {
        val decoded = runCatching {
            URLDecoder.decode(locator, "UTF-8")
        }.getOrDefault(locator)
        val tail = decoded.substringBefore('?')
            .substringAfterLast('/').substringAfterLast(':')
        return tail.takeIf { it.contains('.') && it.isNotBlank() }
            ?.lowercase()
    }

    private fun normalizePath(path: String): String =
        path.replace('\\', '/').replace(Regex("/+"), "/")
            .removeSuffix("/")
}
