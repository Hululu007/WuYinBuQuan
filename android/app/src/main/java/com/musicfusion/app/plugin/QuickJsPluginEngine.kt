package com.musicfusion.app.plugin

import android.content.Context
import android.util.Base64
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * QuickJS 插件引擎实现（静态代码，未编译验证）。
 *
 * API 已按 dokar3/quickjs-kt 1.0.0-alpha13 工件核对（2026-12-16，CI 首跑后；
 * 版本锁定理由见 app/build.gradle.kts：1.1.3 要求 compileSdk 37 + Kotlin 2.4，
 * 与现工具链不兼容，alpha13 是唯一兼容版）：
 * QuickJs.create(jobDispatcher) 长活实例、成员 suspend evaluate<T>(code)
 * （勿 import com.dokar.quickjs.evaluate）、binding 包
 * define(name){ function/asyncFunction } 扩展、typed 单参
 * function<T,R>/asyncFunction<T,R>、memoryLimit（Long 字节，-1 不限）、
 * close()，均真实存在。
 * alpha13 没有 evaluationTimeoutMillis / interruptEvaluation（1.0.7 才引入）：
 * 超时只靠 evalJson 的协程 withTimeout 约束等待（含 await 宿主异步绑定），
 * 打不断忙循环 JS（如 while(true){}），close() 也会等 native 锁——
 * 不可信插件的 CPU DoS 面已知，靠 memoryLimit 限内存 + 工具链整体升级后
 * 换新版 quickjs-kt 恢复中断能力，勿单独升版本号。
 * 真机实测（2026-12-16 首个 APK 冒烟）：evaluate<String> 不解包 JS
 * Promise——async IIFE 的返回值被转成字符串 "Promise"，直接拿去
 * JSONObject 解析即报 Value Promise ... cannot be converted。
 * 故 evalJson 不用 evaluate 的返回值，改走同步宿主绑定 evalResult
 * 回调回传 JSON（见 QuickJsRuntime.evalJson），JS 异步异常也经此传播。
 * 仍待真机验证：绑定异常跨界语义。
 *
 * 每插件独立 QuickJs 上下文。预加载顺序（assets/shims，见 require.js 注释）：
 * 宿主桥接 -> qs.js -> he.js -> cheerio.js -> axios.js -> bundled-libs.js
 * -> 打包原库源码登记（assets/shims/bundled/，见 preloadShims）
 * -> require.js -> 格式引导（MusicFree: module/exports/env；
 * LX: globalThis.lx）-> 插件脚本。
 * 网络只走 __musicFusionHost.network（转 HostNetwork），插件无文件系统。
 * cheerio 为纯 JS 子集优先；纯 JS 选择器不支持时经
 * __musicFusionHost.htmlSelect 转调宿主 Jsoup（见 QuickJsRuntime 绑定，
 * 未编译、Jsoup 未实测；jsoup 1.18.1 坐标已核存在）。
 */
class QuickJsPluginEngine(
    context: Context,
    private val network: HostNetwork,
    /** fix89 按插件 id 读本地 userVariables（只存本机，不进同步/日志）。 */
    private val userVariables: suspend (String) -> Map<String, String> =
        { emptyMap() },
    private val appVersion: String = "0.1.0",
) : PluginEngine {

    private val appContext = context.applicationContext
    private val loaded = ConcurrentHashMap<String, LoadedPlugin>()

    override suspend fun loadPlugin(
        source: String,
        format: PluginFormat,
        pluginIdHint: String?,
    ): LoadedPlugin {
        val runtime = QuickJsRuntime(appContext, network)
        try {
            runtime.preloadShims()
            val plugin = when (format) {
                PluginFormat.MUSICFREE ->
                    loadMusicFree(runtime, source, pluginIdHint)
                PluginFormat.LX -> loadLx(runtime, source)
            }
            // 同 id 重复加载（试运行后正式加载）：先关旧上下文再登记
            loaded.put(plugin.manifest.id, plugin)?.close()
            return plugin
        } catch (e: Exception) {
            runtime.close()
            throw e
        }
    }

    override fun loadedPlugins(): List<LoadedPlugin> = loaded.values.toList()

    override fun unloadPlugin(pluginId: String) {
        loaded.remove(pluginId)?.close()
    }

    private suspend fun loadMusicFree(
        runtime: QuickJsRuntime,
        source: String,
        pluginIdHint: String?,
    ): LoadedPlugin {
        // fix89 env 补齐上游口径：os/lang/userVariables 对象，
        // appVersion 传真实 versionName；userVariables 先按 hint
        // 注入（恢复/重载），导入未知 id 时 manifest 确定后再更新。
        val initialVars = pluginIdHint?.let {
            runCatching { userVariables(it) }.getOrDefault(emptyMap())
        } ?: emptyMap()
        val envJson = JSONObject()
            .put("appVersion", appVersion)
            .put("userVariables", JSONObject(initialVars))
            .toString()
        runtime.evalJson(
            """
            const __env = $envJson;
            globalThis.__mfEnv = __env;
            globalThis.module = { exports: {} };
            globalThis.exports = globalThis.module.exports;
            globalThis.env = {
              appVersion: __env.appVersion,
              os: "android",
              lang: "zh-CN",
              capabilities: { structuredLyric: true },
              get userVariables() {
                return globalThis.__mfEnv.userVariables || {};
              },
              getUserVariables: function () {
                return globalThis.__mfEnv.userVariables || {};
              },
            };
            return null;
            """.trimIndent(),
            timeoutMs = 5_000,
        )
        // 插件脚本在独立函数作用域执行，避免顶层变量污染全局垫片
        runtime.evalJson(
            "(function () {\n$source\n})(); return null;",
            timeoutMs = 10_000,
        )
        val manifestJson = runtime.evalJson(
            """
            let p = globalThis.module.exports || {};
            // fix50：兼容 default 导出与方法别名变体（qq.js 等）：
            // 解包 default、把别名归一到标准方法名，能力探测与
            // Adapters 调用同口径，下拉/搜索不再误判仅取链。
            if (p && typeof p === "object" && p.default &&
                typeof p.default === "object" &&
                (typeof p.search !== "function" ||
                 typeof p.getMediaSource !== "function")) {
              p = Object.assign({}, p.default, p);
              delete p.default;
            }
            const alias = (std, names) => {
              if (typeof p[std] === "function") return;
              for (const n of names) {
                if (typeof p[n] === "function") { p[std] = p[n]; return; }
              }
            };
            alias("search", ["searchMusic", "searchSongs", "musicSearch"]);
            alias("getMediaSource",
              ["getMusicUrl", "getPlayUrl", "playUrl", "musicUrl"]);
            alias("getLyric", ["getLyrics", "lyric", "getLyricText"]);
            alias("getTopLists", ["getTopList", "topLists", "getCharts"]);
            alias("getTopListDetail",
              ["getTopListSongs", "topListDetail"]);
            alias("getRecommendSheetsByTag",
              ["getRecommendSheets", "recommendSheets"]);
            // MV 别名归一（新版网易等带 MV 取流但方法名不一）：
            // 能力探测与 Adapters 调用同口径。
            // fix90 getMvList 是列表方法（params 入参）不是搜索，
            // 不再别名到 mvSearch 以 (item,keyword) 误调；
            // getMusicMv 是正牌 MV 取链（候选对象入参）。
            alias("mvSearch", ["searchMv", "searchMV", "getMv", "searchVideo",
              "getVideo", "mvList"]);
            alias("mvUrl", ["getMusicMv", "getMvUrl", "getMvSource",
              "getVideoSource", "getVideoUrl", "getMvDetail",
              "mvDetail", "getVideoDetail"]);
            alias("recommendedMvs", ["getRecommendMv", "getRecommendMVs",
              "getMvRecommend", "recommendMv", "recommendMvs", "getTopMv",
              "getHotMv", "getNewMv", "mvRecommend", "getMvRecommendations",
              "getRecommendMvList", "getMvRecommendList", "recommendMV",
              "getMVRecommend", "mvRecommendations", "getRecommendedMvs",
              "getMvTopList", "getRecommendVideos", "recommendVideos"]);
            globalThis.__mfPlugin = p;
            // fix90 能力探测只查方法存在性、绝不以 undefined
            // 参数调用插件方法；属性 getter 抛错也不判导入失败
            // （官方示例 suno 插件导入曾报 getTopListDetail 堆栈）。
            const safe = (fn, dflt) => {
              try { return fn(); } catch (e) { return dflt; }
            };
            const hasFn = (name) =>
              safe(() => typeof p[name] === "function", false);
            return {
              platform: safe(() => p.platform || p.name ||
                p.title || "", ""),
              version: safe(() => p.version || "0.0.0", "0.0.0"),
              author: safe(() => p.author || null, null),
              hasSearch: hasFn("search"),
              hasCharts: hasFn("getTopLists"),
              hasPlaylists: hasFn("getRecommendSheetsByTag"),
              hasPlay: hasFn("getMediaSource"),
              hasLyric: hasFn("getLyric"),
              hasMv: hasFn("mvSearch") || hasFn("mvUrl") ||
                hasFn("recommendedMvs") || hasFn("getMvList") ||
                hasFn("getMusicMv"),
              // fix89 MV 推荐能力如实枚举：推荐别名/mvSearch/search
              // 声明 mv|video 类型任一成立；QQ 等无此能力为 false，
              // 发现页不显示不报错（与修改版一致）。
              supportedSearchType: safe(() =>
                Array.isArray(p.supportedSearchType)
                  ? p.supportedSearchType.map(function (t) {
                      return String(t).toLowerCase(); })
                  : [], []),
              hasMvUrl: hasFn("mvUrl") || hasFn("getMusicMv") ||
                hasFn("getMvUrl") || hasFn("getMvSource") ||
                hasFn("getVideoSource") || hasFn("getVideoUrl") ||
                hasFn("getMvDetail") || hasFn("mvDetail") ||
                hasFn("getVideoDetail"), // fix217 酷狗等别名MV取链探测
              hasMvRecommend:
                hasFn("recommendedMvs") || hasFn("mvSearch") ||
                hasFn("getMvList") ||
                safe(() => Array.isArray(p.supportedSearchType) &&
                  p.supportedSearchType.some(function (t) {
                    var v = String(t).toLowerCase();
                    return v === "mv" || v === "video";
                  }), false),
              userVariables: safe(() =>
                Array.isArray(p.userVariables)
                  ? p.userVariables : [], []),
              // fix174 曲谱方法探测：只认曲谱专名方法，
              // getSheetMusicById/sheetMusic 是歌单曲目不算。
              hasScore: hasFn("getScore") || hasFn("searchScore") ||
                hasFn("getMusicScore") || hasFn("getNotation") ||
                hasFn("getTab") || hasFn("searchTab") ||
                hasFn("getGuitarTab") || hasFn("getChord") ||
                hasFn("searchChord"),
              hasAccompaniment: hasFn("accompaniment") ||
                hasFn("searchAccompaniment") ||
                hasFn("getAccompaniment") ||
                hasFn("accompanimentUrl") ||
                hasFn("getAccompanimentUrl") ||
                hasFn("getAccompanimentSource"),
            };
            """.trimIndent(),
            timeoutMs = 5_000,
        )
        val m = JSONObject(manifestJson)
        // fix47：兼容无 platform 导出的 MusicFree 变体（如 qq.js）：
        // 依次从导出 name/title、源码头注释 @name、已知平台关键词推断，
        // 仍无则用源码哈希生成唯一名，不拒导入。
        // fix50：源码头注释元数据（@name/@version/@author）兜底，
        // qq.js 版本 1.6.3 写在头注释、不再显示 0.0.0。
        val headMeta = parseHeadMeta(source)
        val platform = m.optString("platform").ifBlank {
            headMeta["name"] ?: inferMusicFreePlatform(source)
        }
        val caps = mutableSetOf<PluginCapability>()
        if (m.optBoolean("hasSearch")) caps += PluginCapability.SEARCH
        if (m.optBoolean("hasPlay")) {
            caps += PluginCapability.PLAY
            caps += PluginCapability.DOWNLOAD
        }
        if (m.optBoolean("hasLyric")) caps += PluginCapability.LYRIC
        // 二期 MV / 三期伴奏扩展方法别名探测（与 Adapters 别名表一致）
        if (m.optBoolean("hasMv")) caps += PluginCapability.MV
        // fix171 音悦台 search 本体即 MV（无 mvUrl 方法也标 MV）；
        // 电台类平台标 RADIO（旧探测从未接线）。
        if (isMvMusicPlatform(platform)) caps += PluginCapability.MV
        val declaredTypes = buildList {
            val arr = m.optJSONArray("supportedSearchType")
            if (arr != null) for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        if (isRadioPlatform(platform, declaredTypes))
            caps += PluginCapability.RADIO
        if (m.optBoolean("hasAccompaniment"))
            caps += PluginCapability.ACCOMPANIMENT
        // fix174 曲谱能力：曲谱方法/声明类型/曲谱类平台名
        if (m.optBoolean("hasScore") ||
            isScorePlatform(platform, declaredTypes))
            caps += PluginCapability.SCORE
        val manifest = PluginManifest(
            id = "musicfree:$platform",
            name = platform,
            version = m.optString("version").takeIf {
                it.isNotBlank() && it != "0.0.0"
            } ?: headMeta["version"] ?: "0.0.0",
            format = PluginFormat.MUSICFREE,
            author = (if (m.isNull("author")) null
                else m.optString("author").ifBlank { null })
                ?: headMeta["author"],
            capabilities = caps,
            userVariables = PluginHealthStore.parseUserVariableSpecs(
                m.optJSONArray("userVariables")?.toString() ?: "[]"),
            supportedSearchTypes = declaredTypes,
            hasMvRecommend = m.optBoolean("hasMvRecommend") ||
                isMvMusicPlatform(platform),
            hasMvUrl = m.optBoolean("hasMvUrl"),
            hasCharts = m.optBoolean("hasCharts"),
            hasPlaylists = m.optBoolean("hasPlaylists"),
        )
        // fix89 导入时 id 未知：manifest 确定后按真实 id 读本地
        // userVariables 更新 env（getter/getUserVariables 同源）。
        val vars = runCatching { userVariables(manifest.id) }
            .getOrDefault(emptyMap())
        if (vars.isNotEmpty()) {
            runtime.evalJson(
                "globalThis.__mfEnv.userVariables = " +
                    JSONObject(vars).toString() + "; return null;",
                timeoutMs = 5_000,
            )
        }
        return MusicFreeAdapter(manifest, runtime)
    }

    /** 头注释元数据 @name/@version/@author（fix50，MusicFree/LX 共用）。 */
    private fun parseHeadMeta(source: String): Map<String, String> {
        val head = source.take(8192)
        val out = mutableMapOf<String, String>()
        Regex("""@(\w+)\s+([^

*]+)""").findAll(head).forEach { m ->
            val key = m.groupValues[1].lowercase()
            if (key in setOf("name", "version", "author", "description")) {
                out.putIfAbsent(key, m.groupValues[2].trim())
            }
        }
        return out
    }

    /** 无 platform 导出时推断插件名（fix47，qq.js 等变体）。 */
    private fun inferMusicFreePlatform(source: String): String {
        val head = source.take(4096)
        Regex("""@name\s+([^\n\r*]+)""").find(head)
            ?.groupValues?.get(1)?.trim()?.ifBlank { null }
            ?.let { return it }
        val known = listOf(
            "y.qq.com" to "QQ音乐", "qqmusic" to "QQ音乐",
            "music.163.com" to "网易云音乐", "kugou" to "酷狗音乐",
            "kuwo" to "酷我音乐", "qishui" to "汽水音乐",
            "migu" to "咪咕音乐", "bilibili" to "哔哩哔哩",
        )
        val lower = source.lowercase()
        known.firstOrNull { lower.contains(it.first) }
            ?.let { return it.second }
        return "MusicFree插件-" +
            Integer.toHexString(source.hashCode()).takeLast(6)
    }

    private suspend fun loadLx(runtime: QuickJsRuntime, source: String): LoadedPlugin {
        val meta = parseLxMeta(source)
        runtime.evalJson(LX_BOOTSTRAP, timeoutMs = 5_000)
        runtime.evalJson(
            "(function () {\n$source\n})(); return null;",
            timeoutMs = 10_000,
        )
        // 等 inited 事件（插件多在加载时同步/微任务内 send，轮询兜底 5s）
        val initedJson = runtime.evalJson(
            """
            for (let i = 0; i < 50 && !globalThis.__mfLxInited; i++) {
              await globalThis.__musicFusionHost.delay(100);
            }
            return globalThis.__mfLxInited || null;
            """.trimIndent(),
            timeoutMs = 8_000,
        )
        require(initedJson != "null") { "LX 插件未发送 inited 事件" }
        val sources = JSONObject(initedJson).optJSONObject("sources") ?: JSONObject()
        val sourceKeys = sources.keys().asSequence().toList()
        val caps = mutableSetOf(PluginCapability.PLAY, PluginCapability.DOWNLOAD)
        val localActions = sources.optJSONObject("local")?.optJSONArray("actions")
        if (localActions != null &&
            (0 until localActions.length()).any { localActions.optString(it) == "lyric" }
        ) caps += PluginCapability.LYRIC
        val manifest = PluginManifest(
            id = "lx:${meta["name"]}",
            name = meta["name"] ?: "LX 插件",
            version = meta["version"] ?: "0.0.0",
            format = PluginFormat.LX,
            author = meta["author"],
            capabilities = caps,
        )
        return LxAdapter(manifest, runtime, sourceKeys)
    }

    /** LX 头注释元数据（文件最前块注释 @name/@author/@version 等）。 */
    private fun parseLxMeta(source: String): Map<String, String> {
        val head = source.take(4096)
        val out = mutableMapOf<String, String>()
        Regex("""@(\w+)\s+(.+)""").findAll(head).forEach { m ->
            out[m.groupValues[1]] = m.groupValues[2].trim()
        }
        require(out.containsKey("name")) { "LX 插件头注释缺 @name" }
        return out
    }

    companion object {
        /**
         * LX 宿主全局引导：EVENT_NAMES/on/send/request + utils 常用面。
         * request 回调式转 __musicFusionHost.network；crypto 只给摘要类
         * （md5/sha1/sha256 经宿主桥接），AES 等待主流插件实测再补（CI 校准）。
         */
        private const val LX_BOOTSTRAP = """
            globalThis.__mfLxInited = null;
            globalThis.__mfLxHandler = null;
            globalThis.lx = {
              version: "2.0.0",
              env: "mobile",
              EVENT_NAMES: { request: "request", inited: "inited", updateAlert: "updateAlert" },
              on: function (event, handler) {
                if (event === "request") globalThis.__mfLxHandler = handler;
                return Promise.resolve();
              },
              send: function (event, data) {
                if (event === "inited") globalThis.__mfLxInited = data;
                return Promise.resolve();
              },
              request: function (url, options, callback) {
                options = options || {};
                let cancelled = false;
                const headers = Object.assign({}, options.headers || {});
                let body = options.body || null;
                if (options.form) {
                  body = Object.keys(options.form).map(function (k) {
                    return encodeURIComponent(k) + "=" + encodeURIComponent(options.form[k]);
                  }).join("&");
                  if (!headers["Content-Type"]) headers["Content-Type"] = "application/x-www-form-urlencoded";
                }
                globalThis.__musicFusionHost.network({
                  method: (options.method || "GET").toUpperCase(),
                  url: url, headers: headers, body: body,
                  timeoutMs: options.timeout || 15000,
                }).then(function (resp) {
                  if (cancelled) return;
                  let parsed = resp.body;
                  try { parsed = JSON.parse(resp.body); } catch (e) {}
                  callback(null, { statusCode: resp.status, headers: resp.headers, body: parsed });
                }, function (err) { if (!cancelled) callback(err, null); });
                return function () { cancelled = true; };
              },
              utils: {
                crypto: {
                  md5: function (s) { return globalThis.__musicFusionHost.digest("MD5", String(s)); },
                  sha1: function (s) { return globalThis.__musicFusionHost.digest("SHA-1", String(s)); },
                  sha256: function (s) { return globalThis.__musicFusionHost.digest("SHA-256", String(s)); },
                },
                buffer: {
                  from: function (s, enc) { return globalThis.__musicFusionHost.bufferFrom(String(s), enc || "utf8"); },
                  bufToString: function (buf, enc) { return globalThis.__musicFusionHost.bufferToString(String(buf), enc || "utf8"); },
                },
              },
            };
            return null;
        """
    }
}

/**
 * 单插件 QuickJS 上下文（JsRuntime 实现）。
 * 宿主桥接以 JSON 字符串为界：__mfNetwork/__mfDelay/__mfDigest 等底层绑定，
 * JS 侧组装 __musicFusionHost 对象（network 返回 Promise<response>）。
 */
class QuickJsRuntime(
    context: Context,
    private val network: HostNetwork,
) : JsRuntime {

    private val appContext = context.applicationContext
    private val quickJs: QuickJs = QuickJs.create(Dispatchers.Default)
    // crypto.getRandomValues 垫片的随机源（见 randomHex 绑定）
    private val secureRandom = SecureRandom()
    @Volatile private var closed = false

    // evalJson 结果回调表：id -> 等待结果的 deferred（见 evalJson 注释）
    private val evalResults =
        ConcurrentHashMap<Long, CompletableDeferred<Result<String>>>()
    // 同一 QuickJS 上下文串行求值：搜索/歌词/取链并发 evaluate
    // 会在同一 native 上下文交错（真机取链偶发失败嫌疑面），
    // 以 Mutex 串行化，单次求值内部的异步绑定不受影响。
    // 优先级串行锁：取链(priority=10)插队到后台刷新/歌词之前，
    // 否则发现页歌单/榜单多路 eval 各占 15s，点歌排队超时。
    private class EvalWaiter(
        val priority: Int, val seq: Long,
        val job: kotlinx.coroutines.Job?,
    ) {
        val gate = CompletableDeferred<Unit>()
    }
    private val evalLockState = Any()
    private var evalLocked = false
    private var evalHolderPriority = Int.MIN_VALUE
    private var evalHolderJob: kotlinx.coroutines.Job? = null
    // fix146 被取链抢占取消的 eval id：放锁宽限缩到500ms
    private val preemptedJobs =
        java.util.concurrent.ConcurrentHashMap.newKeySet<
            kotlinx.coroutines.Job>()
    private val evalWaiters = mutableListOf<EvalWaiter>()
    private suspend fun evalLock(priority: Int) {
        val self = kotlinx.coroutines.currentCoroutineContext()[
            kotlinx.coroutines.Job]
        val waiter: EvalWaiter
        var preempt: kotlinx.coroutines.Job? = null
        synchronized(evalLockState) {
            if (!evalLocked) {
                evalLocked = true
                evalHolderPriority = priority
                evalHolderJob = self
                return
            }
            // fix146 取链(priority>=10)抢占同插件低优先持锁者
            // （发现页后台聚合/歌词/详情各占15-20s，旧逻辑只
            // 插队等持锁者跑完，点播取链干等）。取消后其
            // handOffLock 500ms 放锁，残留JS交错面同fix48取舍
            if (priority >= 10 && evalHolderPriority <= 5) // fix217 取链抢占歌词/后台，详情用户任务不抢
                preempt = evalHolderJob?.takeIf { it != self }
            waiter = EvalWaiter(
                priority, evalSeq.incrementAndGet(), self)
            evalWaiters.add(waiter)
        }
        preempt?.let {
            preemptedJobs.add(it)
            it.cancel(kotlinx.coroutines.CancellationException(
                "取链优先，低优先插件任务让位"))
        }
        try { waiter.gate.await() } catch (e: CancellationException) {
            val granted = synchronized(evalLockState) {
                if (evalWaiters.remove(waiter)) false
                else true // 已被唤醒授予锁，转交下一位
            }
            if (granted) evalUnlock()
            throw e
        }
    }
    private fun evalUnlock() {
        synchronized(evalLockState) {
            val next = evalWaiters.maxWithOrNull(
                compareBy<EvalWaiter> { it.priority }.thenBy { -it.seq })
            if (next == null) {
                evalLocked = false
                evalHolderPriority = Int.MIN_VALUE
                evalHolderJob = null
                return
            }
            evalWaiters.remove(next)
            evalHolderPriority = next.priority
            evalHolderJob = next.job
            next.gate.complete(Unit) // 锁直接转交，evalLocked 保持 true
        }
    }
    private val evalSeq = AtomicLong(0)

    // fix89 插件 console.warn/error 环形捕获（脱敏后供诊断；
    // 插件内部 catch 后返回空时，健康卡能看到其自报原因）
    private val recentLogDeque =
        java.util.concurrent.ConcurrentLinkedDeque<String>()

    override fun recentLogs(): List<String> =
        recentLogDeque.toList()

    // fix90 宿主侧请求轨迹环（host/状态/耗时/错误类，
    // 不记 headers/Cookie/查询串/直链全文）：插件静默吞错时
    // 健康卡靠它区分官方收紧/第三方源超时/预算掐断。
    private val requestTraceDeque =
        java.util.concurrent.ConcurrentLinkedDeque<PluginRequestRecord>()
    private val requestTraceSeq =
        java.util.concurrent.atomic.AtomicInteger(0)

    override fun recentRequestTrace(): List<PluginRequestRecord> =
        requestTraceDeque.toList()

    override fun requestTraceMark(): Int = requestTraceSeq.get()

    private fun recordRequest(record: PluginRequestRecord) {
        requestTraceSeq.incrementAndGet()
        requestTraceDeque.addLast(record)
        while (requestTraceDeque.size > 40)
            requestTraceDeque.pollFirst()
    }

    init {
        // 单插件内存上限 64MB（alpha13 memoryLimit，字节；-1 为不限）
        quickJs.memoryLimit = 64L * 1024 * 1024
        // 宿主桥接注入（define/asyncFunction 签名已按 alpha13 工件核对）
        quickJs.define("__mfHostNative") {
            asyncFunction<String, String>("network") { requestJson ->
                val req = JSONObject(requestJson)
                val headers = mutableMapOf<String, String>()
                req.optJSONObject("headers")?.let { h ->
                    h.keys().forEach { k -> headers[k] = h.optString(k) }
                }
                // fix90 插件请求 http 升 https（域名源）；裸 IP/
                // localhost 明文升不了，照发并在轨迹明示，
                // 系统 cleartext 拦截时错误类记诊断。不全局
                // 开 usesCleartextTraffic。
                val rawUrl = req.optString("url")
                val hostOf = runCatching {
                    java.net.URI(rawUrl).host?.lowercase()
                }.getOrNull().orEmpty()
                val isIpOrLocal = (hostOf.isNotEmpty() &&
                    hostOf.all { it.isDigit() || it == '.' }) ||
                    hostOf == "localhost" || hostOf.contains(":")
                val cleartext = rawUrl.startsWith("http://") &&
                    isIpOrLocal
                val effectiveUrl = if (
                    rawUrl.startsWith("http://") && !isIpOrLocal
                ) "https://" + rawUrl.removePrefix("http://")
                else rawUrl
                val startedAt = System.currentTimeMillis()
                val resp = try {
                    network.request(
                        url = effectiveUrl,
                        method = req.optString("method", "GET"),
                        headers = headers,
                        body = if (req.isNull("body")) null
                            else req.optString("body"),
                        timeoutMs = req.optLong("timeoutMs", 15_000)
                            .coerceIn(1_000, 60_000),
                    )
                } catch (e: Exception) {
                    recordRequest(PluginRequestRecord(
                        host = hostOf.ifBlank { "未知host" },
                        elapsedMs = System.currentTimeMillis() -
                            startedAt,
                        error = when {
                            e.message?.contains(
                                "cleartext", ignoreCase = true) == true ->
                                "明文被系统拦截"
                            e is java.net.SocketTimeoutException ->
                                "超时"
                            e is java.net.UnknownHostException ->
                                "域名解析失败"
                            else -> "连接失败"
                        },
                        cleartext = cleartext,
                    ))
                    throw e
                }
                recordRequest(PluginRequestRecord(
                    host = hostOf.ifBlank { "未知host" },
                    status = resp.status,
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    cleartext = cleartext,
                ))
                JSONObject()
                    .put("status", resp.status)
                    .put("headers", JSONObject(resp.headers))
                    .put("body", resp.body)
                    .apply {
                        resp.bodyBase64?.let {
                            put("bodyBase64", it)
                        }
                    }
                    .toString()
            }
            asyncFunction<String, String>("delay") { ms ->
                kotlinx.coroutines.delay(ms.toLongOrNull()?.coerceIn(0, 10_000) ?: 0)
                "null"
            }
            function<String, String>("digest") { spec ->
                val sep = spec.indexOf('\n')
                val algo = spec.substring(0, sep)
                val text = spec.substring(sep + 1)
                MessageDigest.getInstance(algo)
                    .digest(text.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
            }
            // 安全随机字节（hex 回传，入参为字节数）：QuickJS 无
            // WebCrypto，而 crypto-js 4.x 无原生随机源时 AES 口令
            // 模式（随机盐）/WordArray.random 直接抛错（4.x 已移除
            // Math.random 回落）。JS 侧以此组装
            // globalThis.crypto.getRandomValues 子集（HOST_BRIDGE_JS）。
            function<String, String>("randomHex") { spec ->
                val count = spec.toIntOrNull()?.coerceIn(1, 1024) ?: 32
                val bytes = ByteArray(count)
                secureRandom.nextBytes(bytes)
                bytes.joinToString("") { "%02x".format(it) }
            }
            function<String, String>("bufferFrom") { spec ->
                val sep = spec.indexOf('\n')
                val enc = spec.substring(0, sep)
                val text = spec.substring(sep + 1)
                val bytes = when (enc) {
                    "base64" -> Base64.decode(text, Base64.DEFAULT)
                    "hex" -> text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    else -> text.toByteArray(Charsets.UTF_8)
                }
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
            function<String, String>("bufferToString") { spec ->
                val sep = spec.indexOf('\n')
                val enc = spec.substring(0, sep)
                val b64 = spec.substring(sep + 1)
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                when (enc) {
                    "base64" -> b64
                    "hex" -> bytes.joinToString("") { "%02x".format(it) }
                    else -> String(bytes, Charsets.UTF_8)
                }
            }
            function<String, String>("log") { msg ->
                Log.i("PluginJS", msg.take(2000))
                if (msg.startsWith("[warn]") ||
                    msg.startsWith("[error]")) {
                    recentLogDeque.addLast(
                        PluginHealthStore.sanitizePluginLog(msg))
                    while (recentLogDeque.size > 5)
                        recentLogDeque.pollFirst()
                }
                "null"
            }
            // evalJson 结果回传（同步绑定）：JS 侧 async 包装完成后调用，
            // 入参 JSON {id, ok, value|error}，value 为已 JSON.stringify
            // 的结果字符串。evaluate 不解包 Promise（真机实测返回字符串
            // "Promise"），结果只能经此回调拿。
            function<String, String>("evalResult") { specJson ->
                val spec = JSONObject(specJson)
                val deferred = evalResults.remove(spec.optLong("id"))
                if (deferred != null) {
                    if (spec.optBoolean("ok")) {
                        deferred.complete(
                            Result.success(spec.optString("value", "null"))
                        )
                    } else {
                        deferred.complete(
                            Result.failure(
                                PluginCallException(
                                    spec.optString("error", "plugin eval error")
                                )
                            )
                        )
                    }
                }
                "null"
            }
            // cheerio 桥接（同步绑定，cheerio API 为同步）：纯 JS 选择器
            // 不支持时 JS 门面才转调。入参 JSON {html, selector}，返回
            // JSON 字符串 [{tag, attrs, text, html}]；失败返回
            // {"error": "..."} 而不跨绑定抛异常（绑定异常语义未校准），
            // 由 JS 门面转抛 MF_CHEERIO_UNSUPPORTED。未编译/Jsoup 未实测：
            // jsoup 1.18.1 坐标已核；allElements/attributes API 形态待编译验证。
            // 注意 Jsoup.parse 会补 html/head/body 且 text() 归一空白，
            // 与纯 JS 路径（不补包裹、text 不归一）结果可能略有差异。
            function<String, String>("htmlSelect") { specJson ->
                val spec = JSONObject(specJson)
                val html = spec.optString("html")
                val selector = spec.optString("selector")
                when {
                    html.length > MAX_HTML_CHARS ->
                        htmlSelectError("html length ${html.length} exceeds limit $MAX_HTML_CHARS")
                    selector.isBlank() -> htmlSelectError("empty selector")
                    else -> try {
                        val doc = Jsoup.parse(html)
                        // 元素数上限（纯 JS 侧计全部节点，此处近似计元素）
                        if (doc.allElements.size > MAX_NODES) {
                            htmlSelectError("element count exceeds limit $MAX_NODES")
                        } else {
                            val elements = doc.select(selector)
                            if (elements.size > MAX_NODES) {
                                htmlSelectError("result count exceeds limit $MAX_NODES")
                            } else {
                                val arr = JSONArray()
                                for (el in elements) {
                                    val attrs = JSONObject()
                                    for (attr in el.attributes()) {
                                        attrs.put(attr.key, attr.value)
                                    }
                                    arr.put(
                                        JSONObject()
                                            .put("tag", el.tagName())
                                            .put("attrs", attrs)
                                            .put("text", el.text())
                                            .put("html", el.html())
                                    )
                                }
                                val json = arr.toString()
                                if (json.length > MAX_RESULT_CHARS) {
                                    htmlSelectError(
                                        "serialized result exceeds limit $MAX_RESULT_CHARS"
                                    )
                                } else {
                                    json
                                }
                            }
                        }
                    } catch (e: Exception) {
                        // Jsoup 选择器解析失败等：以 error JSON 回传
                        htmlSelectError("jsoup select failed: ${e.message}")
                    }
                }
            }
        }
    }

    /** 垫片预加载：顺序固定，桥接对象先于 axios（axios 运行时才取 host）。 */
    suspend fun preloadShims() {
        evalJson(HOST_BRIDGE_JS, timeoutMs = 5_000)
        for (name in listOf("qs", "he", "cheerio", "axios", "webdav", "bundled-libs")) {
            evalJson("${readShimAsset("$name.js")}\nreturn null;", timeoutMs = 5_000)
        }
        registerBundledLibs()
        evalJson("${readShimAsset("require.js")}\nreturn null;", timeoutMs = 5_000)
    }

    private fun readShimAsset(path: String): String =
        appContext.assets.open("shims/$path")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    /**
     * 打包原库登记：crypto-js / dayjs / big-integer 的未修改 vendor 副本
     * 在 assets/shims/bundled/（版本/许可证/integrity 见该目录
     * THIRD_PARTY_NOTICES 与 docs/builtin-shims.md）。
     *
     * 登记方式选 registerBundledSource(源码字符串)，不用直接求值：
     * 三库都是 UMD 构建，求值时探测 module/exports/define/global——
     * 直接在 evalJson 的 async IIFE 里求值，this/module/exports 形态
     * 不可控（MusicFree 引导还会往 globalThis 写 module/exports），
     * 而 bundled-libs.js 的 loadBundled 以受控的 module/exports 垫片
     * 经 new Function 求值，三库都走 CommonJS 分支取 module.exports，
     * 不污染全局。源码以 JSONObject.quote 转义成 JS 字符串字面量传入，
     * evalJson 包装（async IIFE + 回调回传）不受影响。
     *
     * 成本：每插件上下文预加载只读 assets 并把三库源码（合计约
     * 258KB）作为字符串字面量过一遍 QuickJS 解析（解析的是字符串，
     * 不是库代码）；库代码的真正解析/执行推迟到插件首次 require
     * 该模块时（loadBundled 内 new Function），结果按上下文缓存，
     * 加载后源码字符串即释放。不 require 这三库的插件只付登记成本。
     * QuickJS 真机解析耗时待真机实测（Node 侧见
     * tools/bundled-libs-verify.mjs）。
     */
    private suspend fun registerBundledLibs() {
        val bundledLibs: List<Pair<String, String>> = listOf(
            "crypto-js" to "bundled/crypto-js.js",
            "dayjs" to "bundled/dayjs.min.js",
            "big-integer" to "bundled/BigInteger.min.js",
        )
        for ((moduleName, assetPath) in bundledLibs) {
            val source: String = readShimAsset(assetPath)
            evalJson(
                "globalThis.__mfBundled.registerBundledSource(" +
                    "${JSONObject.quote(moduleName)}, " +
                    "${JSONObject.quote(source)});\nreturn null;",
                timeoutMs = 10_000,
            )
        }
    }

    override suspend fun evalJson(script: String, timeoutMs: Long, priority: Int): String {
        check(!closed) { "plugin runtime closed" }
        // alpha13 无 evaluationTimeoutMillis/interruptEvaluation：
        // 超时只靠下方 withTimeout 约束等待，打不断忙循环 JS（见类注释）。
        //
        // 结果回传不用 evaluate 的返回值：真机实测 evaluate<String>
        // 不解包 JS Promise，async IIFE 返回值被转成字符串 "Promise"，
        // 拿去 JSONObject 解析即报 Value Promise ... cannot be
        // converted（首个 APK 导入插件失败即此因）。改由 JS 侧在
        // async 包装完成后经同步绑定 __mfHostNative.evalResult 回调
        // 送回 JSON 字符串，Kotlin 侧以 id 对应 deferred 等待；
        // evaluate 只负责启动求值并等待异步绑定 job，其返回值忽略。
        // JS 同步/异步异常统一经回调以 PluginCallException 传播
        // （旧写法异步 reject 会被吞掉）。
        val id = evalSeq.incrementAndGet()
        val deferred = CompletableDeferred<Result<String>>()
        evalResults[id] = deferred
        val wrapped = """
            (async () => {
              try {
                const __r = await (async () => {
            $script
                })();
                __mfHostNative.evalResult(JSON.stringify({
                  id: $id, ok: true,
                  value: JSON.stringify(__r === undefined ? null : __r),
                }));
              } catch (e) {
                __mfHostNative.evalResult(JSON.stringify({
                  id: $id, ok: false,
                  error: String((e && e.stack) || e),
                }));
              }
            })();
            "pending";
        """.trimIndent()
        // 排队等待不计入执行超时：歌词/搜索先占上下文时，取链若把
        // 等锁时间算进执行超时会未执行先超时（真机 plugin eval
        // timeout）。先等锁再计执行超时；但等锁上限封顶 30s——
        // fix48 真机回归：一次取链挂起后后续搜索/歌单详情/播放
        // 全部排队干等（等锁 40s+执行 22s），界面停在「正在取链」
        // 一分钟无反馈。封顶后快速失败报错，用户可重试/换源。
        try {
            // 后台刷新等锁封顶更短：排太久的后台结果已过期，
            // 不如快速失败让位（负缓存 TTL 内不重试，见 Discover）。
            withTimeout(
                if (priority < 0) 5_000
                else minOf(timeoutMs + 20_000, 30_000)) {
                evalLock(priority)
            }
        } catch (e: TimeoutCancellationException) {
            evalResults.remove(id)
            throw PluginTimeoutException(
                "plugin eval queue timeout（插件忙，稍后重试）")
        }
        var handedOff = false
        val selfJob = kotlinx.coroutines.currentCoroutineContext()[
            kotlinx.coroutines.Job]
        // 超时/取消后锁移交后台，但等待必须有界：残留 JS 永不回调
        // （网络挂起/忙循环）时旧实现锁永占，整个插件上下文永久
        // 卡死，之后每首歌都停在取链（fix48 根因）。宽限 3s 内
        // 回调到达正常放锁；超宽限强制放锁并注销登记，迟到回调
        // 因登记已除被忽略（结果按 id 路由，不串话）。残留求值与
        // 下一 evaluate 理论交错面小于整插件永久卡死，取舍记录于此。
        fun handOffLock() {
            handedOff = true
            CoroutineScope(Dispatchers.Default).launch {
                // fix145 取链被切歌取消后只宽限500ms放锁，
                // 不让残留eval再堵新曲3s
                withTimeoutOrNull(when {
                    priority >= 10 -> 500
                    // fix146 被取链抢占取消的低优先eval只宽限500ms
selfJob?.let { preemptedJobs.remove(it) } == true -> 500
                    priority < 0 -> 800
                    else -> 3_000
                }) {
                    runCatching { deferred.await() }
                }
                evalResults.remove(id)
                deferred.complete(
                    Result.failure(
                        PluginTimeoutException("plugin eval abandoned")))
                evalUnlock()
            }
        }
        return try {
            withTimeout(timeoutMs + 2_000) {
                quickJs.evaluate<String>(wrapped)
                deferred.await().getOrThrow()
            }
        } catch (e: TimeoutCancellationException) {
            handOffLock()
            throw PluginTimeoutException("plugin eval timeout ${timeoutMs}ms")
        } catch (e: CancellationException) {
            handOffLock()
            throw e
        } catch (e: Exception) {
            evalResults.remove(id)
            throw e
        } finally {
            if (!handedOff) evalUnlock()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        // 唤醒仍在等结果的 evalJson，避免关上下文后干等超时
        evalResults.values.forEach {
            it.complete(
                Result.failure(PluginCallException("plugin runtime closed"))
            )
        }
        evalResults.clear()
        // alpha13 close() 会等 native 锁：忙循环插件下可能阻塞调用线程，
        // 调用方勿在主线程 close 不可信插件（已知限制，见类注释）。
        runCatching { quickJs.close() }
    }

    companion object {
        // cheerio 桥接资源上限，与 assets/shims/cheerio.js 对齐
        private const val MAX_NODES = 20_000
        private const val MAX_HTML_CHARS = 5_000_000
        private const val MAX_RESULT_CHARS = 8_000_000

        private fun htmlSelectError(message: String): String =
            JSONObject().put("error", message).toString()

        private const val HOST_BRIDGE_JS = """
            globalThis.__musicFusionHost = {
              network: function (req) {
                return __mfHostNative.network(JSON.stringify(req))
                  .then(function (s) { return JSON.parse(s); });
              },
              delay: function (ms) { return __mfHostNative.delay(String(ms)); },
              digest: function (algo, text) { return __mfHostNative.digest(algo + "\n" + text); },
              bufferFrom: function (text, enc) { return __mfHostNative.bufferFrom(enc + "\n" + text); },
              bufferToString: function (b64, enc) { return __mfHostNative.bufferToString(enc + "\n" + b64); },
              log: function (msg) { return __mfHostNative.log(String(msg)); },
              // cheerio 桥接：入参组 JSON，返回 JSON 字符串
              // [{tag, attrs, text, html}] 或 {"error": "..."}，门面负责解析
              htmlSelect: function (html, selector) {
                return __mfHostNative.htmlSelect(
                  JSON.stringify({ html: html, selector: selector }));
              },
            };
            globalThis.console = {
              log: function () { __musicFusionHost.log([].join.call(arguments, " ")); },
              warn: function () { __musicFusionHost.log("[warn] " + [].join.call(arguments, " ")); },
              error: function () { __musicFusionHost.log("[error] " + [].join.call(arguments, " ")); },
            };
            // QuickJS 无 WebCrypto：补 globalThis.crypto.getRandomValues
            // 子集（仅此一法），随机字节走宿主 SecureRandom 同步绑定
            // randomHex。crypto-js 4.x 探测 globalThis.crypto，
            // 无此垫片其 AES 口令模式（随机盐）会抛错。
            if (!globalThis.crypto ||
                typeof globalThis.crypto.getRandomValues !== "function") {
              globalThis.crypto = {
                getRandomValues: function (array) {
                  var bytes = new Uint8Array(
                    array.buffer, array.byteOffset, array.byteLength);
                  var hex = __mfHostNative.randomHex(String(bytes.length));
                  for (var i = 0; i < bytes.length; i++) {
                    bytes[i] = parseInt(hex.substr(i * 2, 2), 16);
                  }
                  return array;
                },
              };
            }
            // fix89 定时器真取消：真实 id + 取消标记，setInterval 循环
            // 以宿主 delay 驱动，clear 后不再触发（回调异常吞掉，
            // 与旧 setTimeout 口径一致，不拖垮插件 eval）。
            var __mfTimerSeq = 1;
            var __mfTimers = {};
            globalThis.setTimeout = function (fn, ms) {
              var id = __mfTimerSeq++;
              __mfTimers[id] = { cancelled: false };
              __musicFusionHost.delay(ms || 0).then(function () {
                var t = __mfTimers[id];
                delete __mfTimers[id];
                if (t && !t.cancelled) {
                  try { fn(); } catch (e) {}
                }
              });
              return id;
            };
            globalThis.clearTimeout = function (id) {
              if (__mfTimers[id]) __mfTimers[id].cancelled = true;
            };
            globalThis.setInterval = function (fn, ms) {
              var id = __mfTimerSeq++;
              var state = { cancelled: false };
              __mfTimers[id] = state;
              var tick = function () {
                __musicFusionHost.delay(ms || 0).then(function () {
                  if (state.cancelled) return;
                  try { fn(); } catch (e) {}
                  if (!state.cancelled) tick();
                });
              };
              tick();
              return id;
            };
            globalThis.clearInterval = function (id) {
              if (__mfTimers[id]) __mfTimers[id].cancelled = true;
            };
            // fix89 URLSearchParams 最小实现（插件拼查询串常用子集）
            if (typeof globalThis.URLSearchParams !== "function") {
              globalThis.URLSearchParams = function (init) {
                this._pairs = [];
                if (typeof init === "string") {
                  var q = init.replace(/^\?/, "");
                  if (q) {
                    var self = this;
                    q.split("&").forEach(function (part) {
                      if (!part) return;
                      var i = part.indexOf("=");
                      var k = i < 0 ? part : part.slice(0, i);
                      var v = i < 0 ? "" : part.slice(i + 1);
                      self._pairs.push([
                        decodeURIComponent(k.replace(/\+/g, " ")),
                        decodeURIComponent(v.replace(/\+/g, " "))]);
                    });
                  }
                } else if (Array.isArray(init)) {
                  var self2 = this;
                  init.forEach(function (pair) {
                    self2._pairs.push([String(pair[0]), String(pair[1])]);
                  });
                } else if (init && typeof init === "object") {
                  var self3 = this;
                  Object.keys(init).forEach(function (k) {
                    self3._pairs.push([k, String(init[k])]);
                  });
                }
              };
              var __usp = globalThis.URLSearchParams.prototype;
              __usp.get = function (k) {
                for (var i = 0; i < this._pairs.length; i++) {
                  if (this._pairs[i][0] === k) return this._pairs[i][1];
                }
                return null;
              };
              __usp.getAll = function (k) {
                return this._pairs.filter(function (p) {
                  return p[0] === k;
                }).map(function (p) { return p[1]; });
              };
              __usp.has = function (k) { return this.get(k) !== null; };
              __usp.set = function (k, v) {
                this.delete(k);
                this._pairs.push([String(k), String(v)]);
              };
              __usp.append = function (k, v) {
                this._pairs.push([String(k), String(v)]);
              };
              __usp.delete = function (k) {
                this._pairs = this._pairs.filter(function (p) {
                  return p[0] !== k;
                });
              };
              __usp.keys = function () {
                return this._pairs.map(function (p) { return p[0]; })
                  [Symbol.iterator]();
              };
              __usp.values = function () {
                return this._pairs.map(function (p) { return p[1]; })
                  [Symbol.iterator]();
              };
              __usp.entries = function () {
                return this._pairs.map(function (p) {
                  return [p[0], p[1]];
                })[Symbol.iterator]();
              };
              __usp.forEach = function (cb) {
                var self = this;
                this._pairs.forEach(function (p) {
                  cb(p[1], p[0], self);
                });
              };
              __usp.toString = function () {
                return this._pairs.map(function (p) {
                  return encodeURIComponent(p[0]) + "=" +
                    encodeURIComponent(p[1]);
                }).join("&");
              };
              __usp[Symbol.iterator] = __usp.entries;
            }
            // fix89 URL 最小实现（href/protocol/host/hostname/port/
            // pathname/search/hash/origin/searchParams，相对 base 解析）
            if (typeof globalThis.URL !== "function") {
              globalThis.URL = function (url, base) {
                var raw = String(url);
                if (base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(raw)) {
                  var b = new globalThis.URL(String(base));
                  if (raw.indexOf("//") === 0) {
                    raw = b.protocol + raw;
                  } else if (raw.charAt(0) === "/") {
                    raw = b.origin + raw;
                  } else if (raw.charAt(0) === "?") {
                    raw = b.origin + b.pathname + raw;
                  } else if (raw.charAt(0) === "#") {
                    raw = b.origin + b.pathname + b.search + raw;
                  } else {
                    var dir = b.pathname.replace(/[^/]*$/, "");
                    raw = b.origin + dir + raw;
                  }
                }
                var m = raw.match(
                  /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/);
                if (!m) throw new TypeError("Invalid URL: " + raw);
                this.protocol = m[1].toLowerCase();
                var authority = m[2];
                var at = authority.lastIndexOf("@");
                if (at >= 0) authority = authority.slice(at + 1);
                this.host = authority;
                var colon = authority.lastIndexOf(":");
                if (colon >= 0 &&
                    /^\d+$/.test(authority.slice(colon + 1))) {
                  this.hostname = authority.slice(0, colon);
                  this.port = authority.slice(colon + 1);
                } else {
                  this.hostname = authority;
                  this.port = "";
                }
                this.pathname = m[3] || "/";
                this.search = m[4] || "";
                this.hash = m[5] || "";
                this.origin = this.protocol + "//" + this.host;
                this.searchParams =
                  new globalThis.URLSearchParams(this.search);
                this.href = this.origin + this.pathname +
                  (this.searchParams.toString()
                    ? "?" + this.searchParams.toString()
                    : this.search) + this.hash;
              };
              globalThis.URL.prototype.toString = function () {
                return this.href;
              };
              globalThis.URL.prototype.toJSON = function () {
                return this.href;
              };
            }
            // fix169 AbortController/AbortSignal 垫片：QuickJS 无
            // 此 API，番茄畅听·有声书等插件 search 直接抛
            // AbortSignal is not defined（2026-12-27 全插件审计
            // 实测）。最小实现：signal.aborted/reason/onabort/
            // addEventListener/throwIfAborted，AbortSignal.timeout
            // 与 abort 静态法；fetch 认 signal（已中止/中途中止
            // 即 reject，底层宿主请求不真取消、结果丢弃）。
            if (typeof globalThis.AbortController !== "function") {
              var __mfAbortError = function (reason) {
                var e = reason ||
                  new Error("The operation was aborted");
                if (!e.name) e.name = "AbortError";
                return e;
              };
              var __mfMakeSignal = function () {
                var listeners = [];
                var signal = {
                  aborted: false,
                  reason: undefined,
                  onabort: null,
                  addEventListener: function (type, fn) {
                    if (type === "abort" &&
                        typeof fn === "function") {
                      listeners.push(fn);
                    }
                  },
                  removeEventListener: function (type, fn) {
                    listeners = listeners.filter(
                      function (f) { return f !== fn; });
                  },
                  throwIfAborted: function () {
                    if (signal.aborted) {
                      throw __mfAbortError(signal.reason);
                    }
                  },
                };
                signal.__fire = function (reason) {
                  if (signal.aborted) return;
                  signal.aborted = true;
                  signal.reason = __mfAbortError(reason);
                  if (typeof signal.onabort === "function") {
                    try { signal.onabort(); } catch (e) {}
                  }
                  listeners.slice().forEach(function (fn) {
                    try { fn(); } catch (e) {}
                  });
                  listeners = [];
                };
                return signal;
              };
              globalThis.AbortSignal = function () {};
              globalThis.AbortSignal.timeout = function (ms) {
                var s = __mfMakeSignal();
                globalThis.setTimeout(function () {
                  var e = new Error(
                    "The operation was aborted due to timeout");
                  e.name = "TimeoutError";
                  s.__fire(e);
                }, ms || 0);
                return s;
              };
              globalThis.AbortSignal.abort = function (reason) {
                var s = __mfMakeSignal();
                s.__fire(reason);
                return s;
              };
              globalThis.AbortController = function () {
                this.signal = __mfMakeSignal();
              };
              globalThis.AbortController.prototype.abort =
                function (reason) { this.signal.__fire(reason); };
              globalThis.__mfAbortError = __mfAbortError;
            }
            // fix89 fetch 转宿主 network（最小 Response：
            // ok/status/statusText/headers.get/json/text）
            if (typeof globalThis.fetch !== "function") {
              globalThis.fetch = function (input, init) {
                init = init || {};
                var url = typeof input === "string"
                  ? input
                  : (input && input.href) || String(input);
                var headers = {};
                var rawHeaders = init.headers || {};
                if (typeof rawHeaders.forEach === "function" &&
                    !Array.isArray(rawHeaders)) {
                  rawHeaders.forEach(function (v, k) {
                    headers[k] = v;
                  });
                } else if (Array.isArray(rawHeaders)) {
                  rawHeaders.forEach(function (pair) {
                    headers[pair[0]] = pair[1];
                  });
                } else {
                  Object.keys(rawHeaders).forEach(function (k) {
                    headers[k] = rawHeaders[k];
                  });
                }
                var body = init.body;
                if (body != null &&
                    typeof body === "object" &&
                    typeof body.toString === "function" &&
                    body instanceof globalThis.URLSearchParams) {
                  body = body.toString();
                  if (!headers["Content-Type"] &&
                      !headers["content-type"]) {
                    headers["Content-Type"] =
                      "application/x-www-form-urlencoded";
                  }
                }
                var signal = init.signal;
                if (signal && signal.aborted) {
                  return Promise.reject(
                    globalThis.__mfAbortError(signal.reason));
                }
                var request = __musicFusionHost.network({
                  url: url,
                  method: (init.method || "GET").toUpperCase(),
                  headers: headers,
                  body: body != null ? String(body) : null,
                });
                if (signal &&
                    typeof signal.addEventListener === "function") {
                  request = Promise.race([
                    request,
                    new Promise(function (_, reject) {
                      signal.addEventListener("abort", function () {
                        reject(globalThis.__mfAbortError(
                          signal.reason));
                      });
                    }),
                  ]);
                }
                return request.then(function (res) {
                  var respHeaders = res.headers || {};
                  var lower = {};
                  Object.keys(respHeaders).forEach(function (k) {
                    lower[k.toLowerCase()] = respHeaders[k];
                  });
                  var text = res.body != null ? String(res.body) : "";
                  return {
                    ok: res.status >= 200 && res.status < 300,
                    status: res.status,
                    statusText: res.statusText || "",
                    url: res.url || url,
                    headers: {
                      get: function (name) {
                        var v = lower[String(name).toLowerCase()];
                        return v === undefined ? null : v;
                      },
                    },
                    text: function () { return Promise.resolve(text); },
                    json: function () {
                      return Promise.resolve(JSON.parse(text));
                    },
                  };
                });
              };
            }
            return null;
        """
    }
}
