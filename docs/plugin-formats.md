# 插件格式差异清单：MusicFree vs LX

> 2026-12-16 调研。来源：MusicFree 官方插件协议文档 https://musicfree.catcat.work/en/plugin/protocol.html ；maotoumao/musicfree-skills 插件开发说明（搜索摘要）；LX 自定义源 API 技术参考 https://github.com/jun501389541/jj-music/blob/HEAD/docs/research/lx-custom-source-api.md （基于 lx-music-desktop 2.12.5 / lx-music-mobile，API 版本 2.0.0）与 LX 桌面端 userApi 模块说明 https://opendeep.wiki/lyswhut/lx-music-desktop/main-process.user-api 。第三方整理文档与官方实现若有出入，以主流插件实测为准。

## 一句话结论

MusicFree 是「CommonJS 模块导出对象、宿主直接调方法」的全功能插件（搜索/播放/歌词/歌单/榜单都有）；LX 自定义源是「事件总线脚本、只负责取链」的窄接口（无搜索，搜索由 LX 本体内置源完成，脚本只按平台 songmid 换播放链接）。适配层因此不对称：MusicFree 基本直映射，LX 只能提供 play（及 local 源的 lyric/pic），search 能力缺失——LX 插件在本项目中定位为「取链补充源」，不能单独支撑聚合搜索。

## 差异对照表

| 维度 | MusicFree | LX 自定义源 |
|---|---|---|
| 文件形态 | 单个 .js，CommonJS，`module.exports = {...}` | 单个 .js，文件头必须有 `/** @name @version ... */` 元数据块注释（在文件最前） |
| 元数据 | 导出对象字段：`platform`（唯一标识，必填）、`version`、`author`、`srcUrl`（更新地址）、`supportedSearchType`、`userVariables`、`hints` | 头注释字段：`@name/@description/@author/@homepage/@version`；能力在运行时经 `inited` 事件声明 |
| 调用方式 | 宿主直接调用导出对象的 async 方法 | 事件总线：脚本 `lx.on(EVENT_NAMES.request, handler)` 注册，宿主发 `{source, action, info}`，handler 必须返回 Promise |
| 能力范围 | search / getMediaSource / getLyric / getMusicInfo / getAlbumInfo / getPlaylistInfo / getArtistWorks / importMusicItem / importPlaylist / getTopLists 等 | 只有三个 action：`musicUrl`、`lyric`、`pic`；且 lyric/pic 仅 `local` 伪源可用。无 search/歌单/榜单 |
| 源标识 | `platform` 任意字符串，同名视为同一插件 | 只能声明白名单源 key：`kw/kg/tx/wy/mg/local`，与白名单求交集 |
| 搜索 | `search(query, page, type)`，type=music/album/artist/playlist，返回 `{isEnd, data[]}` | 无。歌曲信息（songmid 等）由宿主内置搜索产生后传入 |
| 播放取链 | `getMediaSource(mediaItem, quality)` 返回 `{url, headers?, quality?, maxAge?}`；可省略，此时宿主用 mediaItem 的 `qualities[quality].url` 或 `url` | `musicUrl` action 返回 URL 字符串（≤2048 字符 http(s)）；无 headers 返回通道 |
| 音质枚举 | `low / standard / high / super` 四档；请求音质不可用时宿主自动升/降档重试 | `128k / 320k / flac / flac24bit`，在 inited 的 `qualitys`（原文拼写）中声明 |
| 歌词 | `getLyric(musicItem)` 返回 `{rawLrc?, translation?, romanization?, lines?}`；`lines` 为结构化逐字（毫秒、片段 text 拼等于整行），需宿主 `env.capabilities.structuredLyric`；建议同时给 rawLrc 兜底 | 仅 local 源 `lyric` action 返回 `{lyric, tlyric, rlyric, lxlyric}`；`lxlyric` 为逐字格式 `[分:秒.毫秒]<相对开始,持续>文字`；各字段有长度上限 |
| 歌曲对象 | mediaItem：`id` 必填，可带任意可序列化扩展字段，宿主原样回传给 getMediaSource/getLyric | musicInfo：宿主构造，含 songmid/name/singer 等平台字段，脚本只读 |
| 宿主注入 | 全局 `env`：`env.getUserVariables()`、`env.appVersion`、`env.capabilities`；可 `require` 内置模块：axios、cheerio、crypto-js、dayjs、big-integer、qs、he、webdav 等，其余需打包进插件 | 全局 `globalThis.lx`：`version/env/EVENT_NAMES/on/send/request` 及加密、Buffer/zlib 工具；`fetch/XMLHttpRequest` 不可用，网络只能走 `lx.request(url, options, callback)`（回调式，返回取消函数） |
| 网络 | 插件用 axios 直接发请求（宿主沙箱内） | `lx.request` 由宿主代理（桌面 needle / 移动原生 HTTP），options 含 method/timeout/headers/body/form/formData |
| 沙箱与超时 | 隔离沙箱（桌面 vm.createContext）；安卓 getMediaSource 单次约 10 秒、整次取源约 20 秒，getLyric 约 10 秒（自动搜词 5 秒） | 桌面隐藏 BrowserWindow + contextBridge 隔离；lx.request 超时上限约 60 秒；inited/updateAlert 各限发一次 |
| 更新机制 | `srcUrl` + version 比较，宿主可自动更新 | `updateAlert` 事件提示用户，无自动更新 |
| 下载 | 无独立 download 方法，下载复用 getMediaSource 取链 | 无独立 download，复用 musicUrl |

## 对适配层的影响

1. **能力不对称**：统一接口 `MusicPlugin` 中 LX 适配器只实现 `playUrl`（local 源另加 `lyric`），不声明 search；聚合搜索只跑 MusicFree 插件与本地/NAS，LX 插件作为已入库/已识别歌曲的换源取链通道。UI 上 LX 插件不出现在搜索来源列表，出现在「换源」列表。
2. **歌曲对象透传**：MusicFree mediaItem 的扩展字段必须原样保存回传（存入 Source 的原始 JSON），不能只留 id；LX musicInfo 由宿主按平台字段构造，适配器需保存 source key + songmid。
3. **音质映射**：统一音质档位需双向映射：low↔128k、standard↔320k、high↔flac、super↔flac24bit（近似对应，实际码率以插件返回为准）；MusicFree 的自动升降档重试逻辑宿主侧复刻。
4. **headers 通道**：MusicFree 取链可带 headers，LX 不能；统一接口 PlayUrlResult.headers 对 LX 恒为空，播放器需容忍。
5. **内置模块垫片**：MusicFree 插件依赖 require('axios'/'cheerio'/'crypto-js' 等)，QuickJS 沙箱必须提供这些模块的垫片实现（axios→宿主网络代理、crypto-js→原生加密或 JS 实现），这是适配层最大工作量；LX 插件依赖 globalThis.lx 全套 API 与加密工具，同样要垫。
6. **歌词双格式**：MusicFree lines 结构化逐字与 LX lxlyric 文本逐字都要解析到统一 LyricLine[]；rawLrc/lyric 行级 LRC 做兜底，translation/tlyric 对齐双语。
7. **超时策略**：按 MusicFree 安卓口径设默认：取链 10 秒、歌词 10 秒、搜索 15 秒，超时视为失败走换源/降档，不阻塞队列。
8. **元数据解析**：LX 头注释在文件最前解析；MusicFree 需先在沙箱执行脚本拿到导出对象才能读 platform/version，导入时先隔离试运行。

## QuickJS 选型对比（Android）

| 候选 | 形态 | 体积量级 | 维护状态 | 评价 |
|---|---|---|---|---|
| dokar3/quickjs-kt | Kotlin 协程友好的 QuickJS 绑定，KMP（Android/JVM/Native） | QuickJS 引擎约 1MB 级 | 活跃（2025-11 更新至 QuickJS 2025-04-26，支持 Android 15 64KB 页） | **推荐**：suspend API 与协程天然契合，可在 JVM 上跑适配层单测 |
| Cash App Zipline | Kotlin/JS 模块运行器，内嵌 QuickJS | 同上 | 活跃 | 面向自有 Kotlin/JS 代码下发，官方明示不提供沙箱、勿跑不可信代码，与插件场景不合 |
| whl/quickjs-android 等 Java 封装 | Java JNI 封装 | 同上 | 多数更新停滞 | API 老旧，协程与 Promise 桥接要自己补 |
| Hermes | React Native 引擎 | lean 约 3MB、full 约 4.5MB | 活跃 | 体积 3 倍于 QuickJS，嵌入 API（JSI）重，lean 版无解析器，不适合跑任意插件脚本 |
| Duktape | ES5 为主 | 小 | 停滞 | 插件普遍用 async/await 等现代语法，不可用 |

选型结论：quickjs-kt 1.0.0-alpha13（2026-12-16 CI 首跑后锁定：误写的 1.0.0-alpha14 从未发布；现行版 1.1.3 要求 compileSdk 37 + Kotlin 2.4，与现工具链 compileSdk 35 / Kotlin 2.0.21 不兼容，alpha13 是唯一兼容版，代价是无 evaluationTimeoutMillis/interruptEvaluation、超时打不断忙循环 JS，详见 android/app/build.gradle.kts 与 QuickJsPluginEngine 注释；升级须与工具链整套一起升），每插件独立 QuickJS 上下文，宿主 API 经 binding 注入；沙箱策略见 android 插件引擎代码注释与一期规格第四节。
