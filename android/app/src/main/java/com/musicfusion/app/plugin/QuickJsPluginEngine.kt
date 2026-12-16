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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.security.MessageDigest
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
    private val userVariables: () -> Map<String, String> = { emptyMap() },
    private val appVersion: String = "0.1.0",
) : PluginEngine {

    private val appContext = context.applicationContext
    private val loaded = ConcurrentHashMap<String, LoadedPlugin>()

    override suspend fun loadPlugin(source: String, format: PluginFormat): LoadedPlugin {
        val runtime = QuickJsRuntime(appContext, network)
        try {
            runtime.preloadShims()
            val plugin = when (format) {
                PluginFormat.MUSICFREE -> loadMusicFree(runtime, source)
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
    ): LoadedPlugin {
        val envJson = JSONObject()
            .put("appVersion", appVersion)
            .put("userVariables", JSONObject(userVariables()))
            .toString()
        runtime.evalJson(
            """
            const __env = $envJson;
            globalThis.module = { exports: {} };
            globalThis.exports = globalThis.module.exports;
            globalThis.env = {
              appVersion: __env.appVersion,
              capabilities: { structuredLyric: true },
              getUserVariables: function () { return __env.userVariables || {}; },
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
            const p = globalThis.module.exports || {};
            globalThis.__mfPlugin = p;
            return {
              platform: p.platform || "",
              version: p.version || "0.0.0",
              author: p.author || null,
              hasSearch: typeof p.search === "function",
              hasPlay: typeof p.getMediaSource === "function",
              hasLyric: typeof p.getLyric === "function",
              hasMv: typeof (p.mvSearch || p.searchMv || p.getMv || p.mvUrl ||
                p.getMvUrl || p.getMvSource || p.getVideoSource) === "function",
              hasAccompaniment: typeof (p.accompaniment ||
                p.searchAccompaniment || p.getAccompaniment ||
                p.accompanimentUrl || p.getAccompanimentUrl ||
                p.getAccompanimentSource) === "function",
            };
            """.trimIndent(),
            timeoutMs = 5_000,
        )
        val m = JSONObject(manifestJson)
        val platform = m.optString("platform")
        require(platform.isNotBlank()) { "MusicFree 插件未导出 platform" }
        val caps = mutableSetOf<PluginCapability>()
        if (m.optBoolean("hasSearch")) caps += PluginCapability.SEARCH
        if (m.optBoolean("hasPlay")) {
            caps += PluginCapability.PLAY
            caps += PluginCapability.DOWNLOAD
        }
        if (m.optBoolean("hasLyric")) caps += PluginCapability.LYRIC
        // 二期 MV / 三期伴奏扩展方法别名探测（与 Adapters 别名表一致）
        if (m.optBoolean("hasMv")) caps += PluginCapability.MV
        if (m.optBoolean("hasAccompaniment"))
            caps += PluginCapability.ACCOMPANIMENT
        val manifest = PluginManifest(
            id = "musicfree:$platform",
            name = platform,
            version = m.optString("version", "0.0.0"),
            format = PluginFormat.MUSICFREE,
            author = if (m.isNull("author")) null else m.optString("author").ifBlank { null },
            capabilities = caps,
        )
        return MusicFreeAdapter(manifest, runtime)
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
    @Volatile private var closed = false

    // evalJson 结果回调表：id -> 等待结果的 deferred（见 evalJson 注释）
    private val evalResults =
        ConcurrentHashMap<Long, CompletableDeferred<Result<String>>>()
    // 同一 QuickJS 上下文串行求值：搜索/歌词/取链并发 evaluate
    // 会在同一 native 上下文交错（真机取链偶发失败嫌疑面），
    // 以 Mutex 串行化，单次求值内部的异步绑定不受影响。
    private val evalMutex = Mutex()
    private val evalSeq = AtomicLong(0)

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
                val resp = network.request(
                    url = req.optString("url"),
                    method = req.optString("method", "GET"),
                    headers = headers,
                    body = if (req.isNull("body")) null else req.optString("body"),
                    timeoutMs = req.optLong("timeoutMs", 15_000).coerceIn(1_000, 60_000),
                )
                JSONObject()
                    .put("status", resp.status)
                    .put("headers", JSONObject(resp.headers))
                    .put("body", resp.body)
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
        for (name in listOf("qs", "he", "cheerio", "axios", "bundled-libs", "require")) {
            val code = appContext.assets.open("shims/$name.js")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            evalJson("$code\nreturn null;", timeoutMs = 5_000)
        }
    }

    override suspend fun evalJson(script: String, timeoutMs: Long): String {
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
        return try {
            withTimeout(timeoutMs + 2_000) {
                evalMutex.withLock {
                    quickJs.evaluate<String>(wrapped)
                    deferred.await().getOrThrow()
                }
            }
        } catch (e: TimeoutCancellationException) {
            // alpha13 无 interruptEvaluation：native 求值可能仍在后台跑，
            // 库内互斥会串行化后续 evaluate，残留求值结束（或忙循环永不
            // 结束，见类注释 DoS 面）前后续调用各自再超时。不标记 closed，
            // 慢网络型超时在残留求值完成后仍可恢复使用本上下文。
            // 残留求值日后回调时 id 已不在表中，evalResult 直接忽略。
            evalResults.remove(id)
            throw PluginTimeoutException("plugin eval timeout ${timeoutMs}ms")
        } catch (e: CancellationException) {
            evalResults.remove(id)
            throw e
        } catch (e: Exception) {
            // evaluate 同步抛错（语法错误等）或回调回传的
            // PluginCallException：清理登记后原样上抛
            evalResults.remove(id)
            throw e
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
            // QuickJS 无定时器：setTimeout 以宿主 delay 垫，clearTimeout 一期不取消已排队回调
            globalThis.setTimeout = function (fn, ms) {
              __musicFusionHost.delay(ms || 0).then(function () { try { fn(); } catch (e) {} });
              return 0;
            };
            globalThis.clearTimeout = function () {};
            return null;
        """
    }
}
