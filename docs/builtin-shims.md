# 内置模块垫片策略：axios / cheerio / crypto-js 等

> 2026-12-16。背景：MusicFree 插件可 `require` 宿主内置模块
> （axios、cheerio、crypto-js、dayjs、big-integer、qs、he、webdav），
> QuickJS 沙箱无 Node 环境，必须由宿主提供垫片；LX 插件则依赖
> `globalThis.lx` 全套 API。差异全表见 docs/plugin-formats.md。
> 原则：垫片只给声明过的能力，网络一律走宿主代理（HostNetwork），
> 插件拿不到文件系统与任意 require；垫片 API 表面积按主流插件实测收敛，
> 不追求与原库 100% 兼容。

## 总体实现路径

三层分工：

1. **JS 垫片层**（打包进 App 的 JS 资源，插件上下文创建时预加载）：
   纯逻辑模块直接用 JS 实现或打包原库的浏览器构建。
2. **宿主桥接层**（Kotlin，经 quickjs-kt binding 注入）：
   网络、加密加速、存储等需原生能力的部分，JS 垫片转调宿主函数。
3. **require 分发**：沙箱注入 `require(name)`，只认白名单模块名，
   返回对应垫片；白名单外抛错（插件应自带打包，MusicFree 协议即如此约定）。

服务端（Node）跑下载链路插件时同理：Node 原生有 crypto/Buffer，
axios/cheerio 可用真库，但仍走同一套白名单与网络代理收口，
保证两边插件行为一致。

## 逐模块策略与优先级

### P0（一期搜索/播放闭环必需）

| 模块 | 路径 | 说明 |
|---|---|---|
| axios | JS 垫片 → 宿主桥接 | 只实现插件常用面：`get/post/put/delete/request`、默认 headers、超时、响应 `{data,status,headers}`、JSON 自动解析、arraybuffer 响应（base64 回传）。底层转 HostNetwork，统一 UA/Cookie/超时/日志；拦截器仅支持请求头注入的简化版，实测有插件依赖再补。 |
| crypto-js | JS 打包原库 | 纯 JS 无原生依赖，直接打包 crypto-js 浏览器构建（约百 KB 级）；MD5/SHA/AES/DES/Hmac 全覆盖。性能敏感的大文件加解密走宿主桥接可选加速，一期不做。 |
| qs | JS 垫片自写 | `stringify/parse` 常用选项（arrayFormat、allowDots 关）自写百行内，不引原库。 |
| he | JS 垫片自写 | 只需 `decode/encode` HTML 实体，查表实现。 |
| dayjs | JS 打包原库 | 体积小（约 7KB），直接打包核心构建；插件若用插件扩展（utc 等）实测再补。 |

### P1（歌词/歌单等扩展能力，插件实测驱动）

| 模块 | 路径 | 说明 |
|---|---|---|
| cheerio | JS 门面子集（已实现）+ 宿主桥接兜底 | 原库依赖 parse5 等 Node 生态，QuickJS 内不跑完整 cheerio。已实现纯 JS 子集（`assets/shims/cheerio.js`，预加载顺序 qs→he→cheerio→axios→bundled-libs→require，require 白名单已含 cheerio）：自写容错 HTML 解析器（注释/void/script 原始文本/隐含闭合/未闭合容错、实体解码复用 he 垫片），`cheerio.load(html)`→`$`，选择器覆盖 tag/`*`/`.class`/`#id`/`[attr]`/`[attr=value]`（引号可选）/后代/子代（`>`）/逗号分组/`:first`/`:last`/`:eq(n)`，集合面 `text()/html()/attr()/each()/map().get()/find()/first()/last()/eq()/filter()/children()/parent()` 等只读方法，元素含 `tag` 与 `attrs`/`attribs`。桥接接口：纯 JS 选择器不支持且桥接存在时才转调 `__musicFusionHost.htmlSelect(html, selector)`→JSON 字符串 `[{tag,attrs,text,html}]` 或 `{"error":...}`，Android 侧 `QuickJsPluginEngine` 以同步原生绑定转 Jsoup 查询（依赖 `org.jsoup:jsoup:1.18.1`，CI 编译通过、Jsoup 路径待真机实测）；桥接结果无 DOM 树，`find/children/parent` 明确抛错。边界与未覆盖：`+`/`~` 组合器、属性运算符（`~=`/`^=`/`$=`/`*=`/`|=`）、`:nth-child`/`:contains`/`:not` 等其它伪类（有桥接时转 Jsoup，无桥接抛 `MF_CHEERIO_UNSUPPORTED`，不静默返回空）、DOM 写方法与 `$(html)` 建节点；不自动补 html/head/body 包裹，纯 JS `text()` 不归一空白（Jsoup 桥接路径会归一）；HTML 长度（5M 字符）与节点数（20000）超限抛 `MF_CHEERIO_TOO_LARGE`。主流插件实测命中未覆盖面再扩子集。 |
| big-integer | JS 打包原库 | 纯 JS，直接打包；部分平台签名算法依赖。 |
| Buffer / zlib（LX） | 宿主桥接 | LX 注入的工具：Buffer 常用面（from/toString base64/hex/utf8）JS 自写；zlib inflate/deflate 转宿主 java.util.zip。 |
| lx 全局 API | 宿主桥接 + JS 门面 | `lx.on/send/request` 事件总线 JS 门面，request 转 HostNetwork（回调式）；加密工具（md5/aes/rsa 等）按 LX 桌面端注入面逐个桥接原生实现，清单以主流 LX 源实测为准。 |

### P2（明确推迟）

| 模块 | 说明 |
|---|---|
| webdav | Any Listen 式 WebDAV 曲库是宿主功能，不经插件；MusicFree 插件用 webdav 的场景罕见，推迟到有实测需求。 |
| axios 拦截器全兼容、cheerio 操作 DOM 写方法与未覆盖选择器扩面 | 只读抓取场景用不到 / 已有 Jsoup 桥接兜底，推迟到实测命中。 |

## 安全与资源收口

- 每插件独立 QuickJS 上下文，垫片预加载后冻结全局（Object.freeze 关键对象），
  插件改垫片不影响其他插件（上下文隔离本身已保证）。
- 网络代理统一：超时（search 15s / play 10s / lyric 10s）、响应体大小上限、
  重定向跟随上限、Cookie 只进插件私有存储。
- 内存与执行时长：QuickJS runtime 设内存上限，单次调用超时取消；
  cheerio 纯 JS 解析与 Jsoup 桥接均限 HTML 长度、节点/结果数与序列化大小，
  防超大页面撑爆。
- 垫片版本随 App 发布，插件导入时记录其 require 的模块清单，
  缺垫片时在插件管理页明示「缺失模块 X」而非运行时静默失败。

## 验证方式

- Node 侧先行：tools/plugin-verify.mjs 已用 mock 插件验证适配语义；
  垫片 JS 层在 Node 里以同名 require 跑主流插件的调用面回归。
- Android 侧：quickjs-kt binding 已接入且 CI 编译通过（alpha13 锁定，
  无忙循环中断）；待真机用虚构插件 + 真实主流插件（用户自备）做
  搜索/取链/歌词冒烟。crypto-js/dayjs/big-integer 目前只有打包接入层
  （`assets/shims/bundled-libs.js`），原库未打包进构建，require 时
  明确报缺失——打包原库是未做项。
- 优先级以实测为准：导入主流插件统计 require 清单与 API 用法，
  P1 项按实际命中率排期，不预先全做。
