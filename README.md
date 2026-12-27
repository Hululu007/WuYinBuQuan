# 五音不全（music-fusion）

仓库：https://github.com/shanmuxin86/WuYinBuQuan （公开，AGPL-3.0，见根目录 `LICENSE`）。2026-12-16 建仓并推送，`server` 与 `android` 两条 CI 已双绿（android 首个 debug APK 在 CI 的 `android-debug` artifact），真机冒烟进行中。

> **版本里程碑（2026-12-27）**：应用模块化为大方向调整，版本自 **v0.5.0** 起（不接 v0.4.91 后递增），后续 v0.5.x 递增；安装包全包内置六大应用模块（发现/MV/K歌/演奏/写歌/电台），向导场景只启用不下载。
>
> **里程碑版本路线（2026-12-27 用户定版）**：v0.5 模块化+发现听歌做全、真机通过 → v0.6 MV → v0.7 K歌 → v0.8 演奏 → v0.9 写歌 → v0.10 电台 → v1.0 全模块齐。每模块做全+真机测试没问题才升里程碑；中间小修 v0.5.x 等递增。排期原则：中间贯穿式修改和新增各板块功能不影响原来里程碑排期；各功能板块主骨架功能优先并进开发排期。
>
> 项目名：**五音不全**（现四类：听歌 / 看 MV / K 歌 / 电台；v1.0.0 为缺少第五类「演·乐器演奏」的正式发布起点，演奏在 1.0 后补齐，届时是否改名「五音齐全」待定——「五音不全」带幽默风趣、凡事不求满的人生哲学，不预设改名）

融合听歌、MV、K 歌、收音机四类功能的自托管音乐系统。自研新项目，不 fork 现有项目；不自建版权曲库，在线内容全部由用户安装的音源插件提供（兼容 MusicFree 与 LX 两种插件格式），不做社交社区。听书不进本项目，以后单独立项。

## 整体规划：七字闭环

这款音乐软件的目标是把关于音乐的完整闭环收进一个应用，七个字概括（顺序与底部菜单默认序发现→MV→K歌→演奏→写歌→电台一致）：**搜·听·看·唱·演·写·存**。

| 字 | 含义 | 覆盖 |
|---|---|---|
| **搜** | 在线/离线音乐搜索 | 在线音源插件聚合搜索、本地音乐、NAS 曲库、听歌识曲 |
| **听** | 音乐/电台播放 | 在线与本地播放、逐字歌词、电台收音机 |
| **看** | 音乐 MV | MV 搜索/播放/下载，与听歌同曲同进度切换 |
| **唱** | KTV 式歌曲点唱 | 点歌队列、原唱/伴奏、升降调、无线麦、打分录音 |
| **演** | 乐器演奏 | 虚拟乐器演奏（钢琴/吉他等）、曲谱跟弹练习 |
| **写** | 写歌创作 | 自己写歌词曲管理、AI 写歌与资源生成 |
| **存** | 下载存储 | 下载到本地或自托管 NAS 服务器，曲库管理与跨端同步 |

搜→听/看/唱/演/写→存→再搜，构成音乐从发现、消费、参与、创作到收藏的完整闭环：不只是播放器，而是能听、能看、能唱、能演、能写、能存的一体化音乐应用。

**大版本分界（2026-12-21 定版）**：v1.0.0 为缺少乐器演奏功能的「五音不全」正式发布起点——四类（听、看、唱、电台）真机可用、黄金路径通过、搜与存完整即可正式发布，不等第五类；「演·乐器演奏」在 1.0 之后补齐（至少一种乐器可演奏、能跟随歌曲伴奏/曲谱练习）。演奏补齐后是否更名「五音齐全」待定，不预设改名。

## 定位与形态

- **客户端独立模式优先**：手机/平板/电视 App 不部署服务端也能用——装在线音源插件即可搜索播放、下载到本机、播放本地文件，歌单收藏本地可用。
- **服务端可选增强**：需要管理 NAS 本地音源文件时，再部署服务端（Docker 到家用 NAS）并在客户端配置地址账号，启用 NAS 曲库、下载入库到 NAS、歌单/收藏/历史跨端同步；服务端不可达时自动降级独立模式。
- **统一歌曲身份**：同一首录音为一个 Recording 实体，挂本地文件、NAS 文件、在线音源、MV 视频、伴奏轨五种来源，听歌/MV/K 歌三模式同歌、同队列、同进度切换。
- **插件混合执行**：搜索/播放/歌词在客户端执行（Cookie 不出本机）；下载入库服务端和客户端都可以，用户下载时选目标（本机/NAS）。

## 技术栈（选 A，2026-12-16 拍板）

| 包 | 技术 | 说明 |
|---|---|---|
| `protocol/` | TypeScript 类型 | 共享协议：统一歌曲身份、插件能力声明与接口、API 类型、同步合并模型 |
| `server/` | Node.js + TypeScript + SQLite | NAS Docker 部署；扫描去重、多用户、转码、Subsonic API、下载入库 |
| `web/` | TypeScript SPA（工程未建） | 现行 Web 为服务端内嵌页（后台/播放/迷你/点歌/无线麦）；独立 SPA 待建 |
| `android/` | Kotlin + Compose + Media3 | 手机/平板/电视一套代码；内嵌 QuickJS 跑插件 |

## 服务端部署（可选）

App 独立模式不用服务端；要 NAS 曲库、下载入库到 NAS、跨端同步时，再把 `server/` 用 Docker 部署到家用 NAS。**目前没有发布到任何镜像仓库的预构建镜像，需把仓库放到 NAS 上本地 build**（构建上下文为仓库根目录，只拷 `server/src`，Node 24 直跑源码）。

通用步骤（群晖/威联通图形界面见详细版）：

```bash
cp server/.env.example server/.env   # 改 MUSIC_DIR_HOST 为曲库在 NAS 上的绝对路径（群晖 /volume1/music、威联通 /share/Music）
                                     # 建议同时设 SUBSONIC_PASSWORD 作为管理员密码；端口冲突改 MUSIC_FUSION_PORT
docker compose -f server/docker-compose.yml up -d --build
```

- **通用 docker compose**：如上，在仓库根目录执行；`ps` 看健康状态、`logs -f` 看扫描进度。
- **群晖 Container Manager**：仓库拷到 NAS（如 `/volume1/docker/music-fusion`）→ 项目 → 新增，路径选仓库的 `server` 目录、用现有 `docker-compose.yml` 构建启动（上下文 `..` 自动指仓库根，目录结构不能拆散）。
- **威联通 Container Station**：应用程序 → 创建，导入/粘贴 `server/docker-compose.yml`；若构建报找不到 `server/Dockerfile` 或 `.env` 变量不生效（图形界面项目目录与仓库根不一致），改走 SSH 命令行方式或把 `context` 改成仓库根绝对路径。
- **首次启动**：浏览器开 `http://NAS_IP:8787/` 管理后台 → 建首个管理员（env 引导账号登录，或开放模式下在「用户管理」自助创建后立刻设密码；开放模式任何能访问端口的人都能抢先建管理员，不要暴露公网）→ App 里填服务端地址 `http://NAS_IP:8787` 与账号连接 → 后台点「扫描曲库」对账新文件。曲库卷必须可写（下载/封面/转码缓存都要写，不要挂 `:ro`），数据卷（默认 `server/data`）务必纳入 NAS 备份。

详细版（首次启动全流程、PUID/PGID 权限、备份、端口占用/扫不到歌/防火墙/反向代理 HTTPS 等常见问题）：[docs/deploy.md](docs/deploy.md)。

## 分期与实际推进

原分期：一期听歌闭环 + 电台最小集，二期 MV，三期 K 歌。实际推进已把二、三期与多项增强（识曲、可视化、桌面歌词）提前落地到代码层：服务端/protocol 侧经 Node 实跑验证，Android 侧经 CI 编译通过、待真机逐项验证（见下「功能状态表」三档口径，不要把静态接线读成真机已通）。

## 状态（2026-12-16）

口径三档，诚实标注：**已实现实跑** = Node 验证脚本实际运行通过（虚构数据）或 CI 实际构建通过；**静态待真机** = Android 代码已写且 CI 编译通过（`android` CI 绿、debug APK 已产出），但功能未在真机逐项验证；**未做** = 尚未实现或只有预留接口。Android 全部功能目前最高只到「静态待真机」——真机冒烟进行中，未逐项确认前不宣称可用。

### 功能状态表

| 功能 | 状态 | 说明 |
|---|---|---|
| protocol 共享协议（统一歌曲身份、插件能力、同步合并、转码档位、MV/K歌/识曲/可视化类型） | 已实现实跑 | `tsc --noEmit` 严格模式通过，server CI 含此步 |
| 插件双格式适配（MusicFree 全功能 / LX 只作换源取链，无 search） | 已实现实跑（逻辑）/ 静态待真机（Android QuickJS 引擎） | Node mock 插件验证调用链；真实主流插件未测（不内置，用户自备）。quickjs-kt 锁定 1.0.0-alpha13（唯一兼容现工具链版，无忙循环中断，见 docs/plugin-formats.md） |
| JS 垫片 axios/qs/he/cheerio 子集 + require 白名单 | 已实现实跑（Node）/ 静态待真机 | cheerio 纯 JS 子集 + Jsoup 桥接兜底；crypto-js 4.2.0/dayjs 1.11.13/big-integer 1.6.52 原库已 vendor 进 `assets/shims/bundled/` 并登记接入（懒求值，见 docs/builtin-shims.md），Node 向量实跑通过，待 CI 编译+真机 |
| 服务端：扫描去重、Range 流、Subsonic 子集、多用户、下载入库（本机/NAS 双路的 NAS 路）、同步合并（LWW/歌单并集/墓碑/低置信入匹配队列）、转码（缓存+并发上限+LRU）、歌词/封面接口、Web 管理后台 | 已实现实跑 | 零运行时依赖，Node 直跑源码；Docker 镜像未实际 build 验证、无预构建镜像 |
| Web 内嵌页：管理后台 `/`、播放 `/player`（含 MV 子集）、迷你/桌面歌词 `/mini`、扫码点歌 `/karaoke/join`、无线麦 `/karaoke/mic` | 已实现实跑 | 独立 Web SPA（`web/`）未做，内嵌页为现行交付 |
| Android 六入口（发现/曲库/MV/K歌/电台/我的）+ 双主题（经典 MusicFree 风 / 歌词舞台 Folia 风，播放页可独立选）+ TV 左栏焦点布局 | 静态待真机 | CI 编译通过；TV 焦点、双主题观感待真机/电视走查 |
| Android 听歌闭环（聚合搜索、播放队列换源、逐字/双语/伪逐字歌词、Room 本地库、本地扫描、本机下载、封面 Coil+Palette、转码档位选源） | 静态待真机 | 播放回归修复（乐观切歌/失败上报）有 Node 源码断言+逻辑模型验证 |
| MV 剧院（同频切换/漂移校正/动态背景）+ MV 频道（候选选择、下载入库） | 服务端已实现实跑 / Android 静态待真机 | 服务端 MV 扫描挂载、列表/流、target=mv 下载入库、ffprobe 探测均实跑 |
| K 歌队列/伴奏候选合并去重/双轨播放/升降调 | 逻辑已实现实跑 / Android 静态待真机 | vocal_reduction 降人声处理未做（原样播放并标记） |
| K 歌打分（音高检测、参考行生成、参考轨离线分析、逐句结算） | 逻辑已实现实跑 / Android 静态待真机 | 真人声调参待真机 |
| K 歌录音（混响、伴奏 PCM 旁路混音写 WAV、上传服务端录音管理） | 服务端已实现实跑 / Android 静态待真机 | 升降调演唱时录到的伴奏为原调（已知限制） |
| 扫码点歌（信令建房/加入/queue、手机点歌页、Android host 建房/二维码/轮询执行回 ack/state） | 服务端+手机页已实现实跑 / Android host 静态待真机 | 客人免账号，hostToken 不进二维码 |
| 无线麦信令 + WebRTC host（手机页 getUserMedia/RTCPeerConnection、Android WebRtcMicHost 每路一 PC、远端轨 tap 喂打分/录音） | 信令+手机页已实现实跑（mock SDP/ICE）/ Android host 静态待真机 | 真浏览器开麦需 HTTPS 安全上下文；端到端延迟未测（达标线 ≤150ms，见 docs/wireless-mic.md）；自研实时混音/混响/啸叫抑制未做，实时出声靠 WebRTC 默认通路 |
| 电台（目录/收藏/自定义导入/直播流）+ 电台定时录制 | 服务端录制已实现实跑 / Android 静态待真机 | 录制含 ICY 去交织、PLS 解析；HLS 录制未做（明确失败） |
| 听歌识曲（服务端骨架、command 引擎、AcoustID 查库） | 已实现实跑（mock 命令/mock HTTP） | 默认无引擎时明示 unconfigured 不伪造；AcoustID 需用户自备 key + fpcalc（Docker 镜像未装）；未调用真实 AcoustID 验证；HTTP 引擎适配器（RECOGNITION_ENGINE_URL）未做；Android 识曲 UI 未做 |
| 可视化（FFT 频带引擎、播放器音频会话真实数据、舞台频谱条+全屏窗口） | 引擎逻辑已实现实跑 / Android 静态待真机 | 无权限/无数据时静默占位明示，不伪造频谱 |
| 桌面歌词（Android 悬浮窗：权限引导/拖动移位；Web `/mini` 桌面歌词模式） | Web 已实现实跑 / Android 静态待真机 | |
| 插件备份导出/导入（单 JSON、含脚本与启停、不含 Cookie/plugin_kv） | Node 镜像已实现实跑 / Android 静态待真机 | 恢复后需登录的插件重新配置 |
| 固定 debug 签名（`android/app/debug-signing.p12`，密码公开、仅调试） | 已实现实跑 | CI 每轮同签名，debug 包可覆盖升级不丢插件数据；绝不用于正式分发 |
| release 签名流程（版本策略、ABI 三档、Secrets 注入、验签拒绝 unsigned/debug 包） | 流程已落地、未实跑 | 尚未生成真实 release keystore、未配 Secrets、未出过正式包；步骤见 docs/release-signing.md |
| CI | 已实现实跑（双绿） | `server.yml`：protocol 类型校验 + 全部 42 个验证脚本；`android.yml`：Gradle 8.9 assembleDebug（暂无 Gradle Wrapper，lint 非阻断占位）；`release.yml`：手动触发，未实跑 |

未做清单（汇总）：独立 Web SPA、webdav 垫片、降人声处理、自研实时混音/啸叫抑制、HLS 电台录制、HTTP 识曲引擎、Android 识曲 UI、音频指纹实际计算、protocol 模型代码生成（手写同构）、车机布局、Gradle Wrapper、lint 基线、Docker 实 build、真实 Subsonic 客户端联调、正式 release 首发。逐项细节见 `docs/phase1-checklist.md`。

## 验证脚本（tools/，共 49 个，Node 直跑）

| 脚本 | 覆盖 |
|---|---|
| `plugin-verify.mjs` | 双格式 mock 插件 search/play/lyric 调用链 |
| `plugin-backup-verify.mjs` | 插件备份 JSON 组装/解析/校验（往返一致、坏 JSON/错标识/版本不支持/缺脚本明确报错、停用状态保留、plugin_kv/Cookie 不进备份、恢复新增/覆盖/失败不中断） |
| `shims-verify.mjs` | axios/qs/he/cheerio 垫片 + require 白名单 + 打包原库登记接口 |
| `bundled-libs-verify.mjs` | vendor 原库 crypto-js/dayjs/big-integer 宿主同序预加载 + 已知向量（MD5/SHA256/Hmac/AES、dayjs format/add、bigInt 大数）+ sha256 与 THIRD_PARTY_NOTICES 一致性 |
| `quickjs-bridge-verify.mjs` | 宿主桥接 JS 与 LX 引导 |
| `merge-verify.mjs` | 聚合搜索归并、换源排序 |
| `server-verify.mjs` | 扫描、Range 流、Subsonic、认证 |
| `download-sync-verify.mjs` | 下载入库、同步合并、墓碑 |
| `transcode-cache-verify.mjs` | 转码缓存命中/失效、并发上限、getLyrics |
| `transcode-lyrics-verify.mjs` | 转码参数与歌词接口 |
| `transcode-tier-verify.mjs` | 客户端转码档位选择逻辑 |
| `cache-lru-verify.mjs` | 转码缓存 LRU 容量淘汰 |
| `admin-verify.mjs` | Web 管理后台接口 |
| `wireless-mic-verify.mjs` | 手机无线麦原型逻辑（三期平行验证） |
| `users-webplayer-verify.mjs` | 多用户 CRUD/角色、Web 播放子集 |
| `admin-library-verify.mjs` | 曲库健康、匹配确认队列、文件名标签解析 |
| `plugin-match-verify.mjs` | 插件清单接口、同步低置信自动入队 |
| `metadata-cover-verify.mjs` | 内嵌封面落盘 .covers、无依赖回落 |
| `mv-verify.mjs` | 二期 MV 同频状态机、漂移校正、音轨接管判定 |
| `mv-server-verify.mjs` | 二期 MV 库扫描挂载、列表/流接口 |
| `mv-download-verify.mjs` | 二期 MV 下载入库 target=mv、ffprobe 探测/回落、offset 粗估 |
| `mv-local-download-verify.mjs` | MV 候选行内一键播放/下载本地/NAS、本机 MV 离线入库 |
| `karaoke-verify.mjs` | 三期 K 歌音高检测（自相关基频 mock 信号）、伴奏三级策略与打分纯逻辑 |
| `web-mv-verify.mjs` | Web 播放页 MV 子集（/api/mv 列表、进度对齐/漂移校正标记、stream Range） |
| `karaoke-queue-verify.mjs` | 三期 K 歌点歌队列（加/删/顶/切/播完/重复点歌）、伴奏候选合并去重与可信度 |
| `karaoke-scoring-verify.mjs` | 三期 K 歌打分管线（增量逐句结算/延迟校准/中值平滑）、双轨漂移与原唱/跟唱/伴唱音量 |
| `karaoke-signaling-verify.mjs` | 三期 K 歌无线麦信令（建房/加入/转发隔离/满员/过期） |
| `karaoke-reference-verify.mjs` | 三期 K 歌标准音高参考行生成（逐字词窗采样/插值/覆盖率）、双行歌词对齐、扫码点歌 queue 信令契约、录音混响参数 |
| `karaoke-mic-verify.mjs` | 三期 K 歌手机无线麦 WebRTC 页（/karaoke/mic 标记/CSP/HEAD、offer/answer/ice/bye 信令闭环 mock 与隔离） |
| `karaoke-join-verify.mjs` | 三期 K 歌扫码点歌手机页（/karaoke/join 标记/接线、加入/搜歌/queue 信令往返隔离） |
| `karaoke-recordings-verify.mjs` | 三期 K 歌录音管理接口（上传/列表/Range 流/PATCH/删除、鉴权隔离/admin） |
| `karaoke-reference-track-verify.mjs` | 三期 K 歌参考音高轨离线分析（人声 PCM 批量 estimatePitch、倍频折叠/中值/缺口插值、参考行集成打分） |
| `radio-recordings-verify.mjs` | 电台定时录制接口（立即/定时录流、ICY 去交织、PLS 解析、HLS 明确失败、并发/大小上限、重启恢复、鉴权隔离） |
| `visualizer-verify.mjs` | 增强项可视化引擎纯逻辑（FFT 幅度对数频带分箱、dB 归一化、平滑/峰值保持衰落、波形包络/电平、坏输入回落） |
| `recognition-command-verify.mjs` | 识曲 command 引擎（模板切分、一步/fpcalc 两种 stdout、失败/超时/超限、URL 未实现明示；mock 命令） |
| `recognition-acoustid-verify.mjs` | 识曲 AcoustID 查库（mock fpcalc + mock HTTP：解析/无结果/API 错误/未配置明示/key 不回显，不调用真实 AcoustID） |
| `recognition-verify.mjs` | 听歌识曲骨架（未配置落 unconfigured 明示不伪造、mock 引擎虚构标注、radio 当前曲共用链、非法/超限、鉴权隔离/admin、删除清理、重启恢复、protocol 纯逻辑） |
| `mini-player-verify.mjs` | Web 迷你播放页 + 桌面歌词模式（/mini 标记/接线/快捷键/MediaSession、无外部资源、脚本可编译、HEAD、/player 与 /admin 入口、stream Range、逐字歌词回读） |
| `playback-regression-verify.mjs` | 播放回归修复（源码断言：乐观切歌/代次守卫/失败上报/QuickJS 串行化；纯逻辑模型模拟新队列语义） |
| `compose-verify.mjs` | 部署配置静态校验（compose 结构/变量默认值/健康检查/曲库卷可写、.env.example 覆盖代码 env、deploy 文档关键词；不实 build Docker） |
| `lyric-adapters-verify.mjs` | protocol 歌词适配（LRC offset/多时间戳/增强标签、译文最近对齐、行归一化、lxlyric 挂 tlyric；与 Android 同语义） |
| `accompaniment-pcm-verify.mjs` | 伴奏 PCM 转换镜像（PCM16/Float 下混、44.1k→48k 重采样、不支持编码拒绝） |
| `discover-recommend-verify.mjs` | 改名（曲库->我的/原我的->设置）+ 设置四分组 + 发现页空载推荐（最近/收藏/本地/插件榜单）静态断言 |

全部脚本：`for f in tools/*-verify.mjs; do node "$f"; done`（转码类需 ffmpeg，缺失时退化断言）。
