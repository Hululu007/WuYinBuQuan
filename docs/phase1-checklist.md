# 五音不全：一期收尾清单

> 对照一期规格（`~/workspace/proactivity/music-phase1-spec-2026-12-16.md`）
> 逐项状态。状态口径：
> **✅实跑** = Node 侧实际运行验证通过（tools/*-verify.mjs）；
> **🟡静态** = Android 代码已写且 CI 编译通过（2026-12-16 server/android 双 CI 已绿，debug APK 已产出），但未真机逐项验证；
> **⬜未做** = 一期范围内尚未实现。
> 更新：2026-12-16。

## 一期验收五条

| # | 验收项 | 状态 | 证据/缺口 |
|---|---|---|---|
| 1 | 客户端独立使用（装插件在线播放、下载本机、本地文件） | 🟡静态 | Android 六入口（发现/曲库/MV/K歌/电台/我的）/插件引擎/下载/本地扫描代码齐，CI 编译通过、未真机；服务端可选增强已通 |
| 2 | MusicFree/LX 插件聚合搜索、在线播放、逐字歌词 | 🟡静态+✅逻辑 | 双格式适配、归并、垫片、桥接 JS 均 Node mock 实跑；真实插件未测（不内置，用户自备后测）；LX 无 search 只作换源（已定） |
| 3 | 下载本机/NAS 入库带标签封面歌词 | ✅服务端/🟡客户端 | 服务端下载入库实跑；本机下载静态、写标签 NoOp 占位；封面落盘已通（见下），歌词入库靠插件拉取缓存 |
| 4 | 电台目录/收藏/自定义流播放 | 🟡静态 | radio-browser 客户端、M3U/PLS 导入、收藏、直播流+睡眠定时静态代码，未真机 |
| 5 | Subsonic API 被现有客户端连接 | ✅子集 | ping/getArtists/getAlbumList2/search3/stream/getCoverArt/getLyrics/getMusicFolders 实跑；未用真实 Subsonic 客户端联调 |

## 规格逐项

### 仓库与模块（规格 §二）
- ✅ monorepo 四包 protocol/server/web/android；protocol 类型 tsc 严格校验通过
- ⬜ protocol OpenAPI/JSON Schema 与 Android 模型生成（现为手写同构模型，靠语义对齐）
- 🟡 Web 为服务端内嵌页（后台+播放子集），独立 SPA 工程未建（一期子集口径）

### 数据模型（规格 §三）
- ✅ Recording/Source 统一身份、匹配顺序（ISRC→指纹→模糊）、低置信入匹配队列（同步自动入队+后台确认合并）
- ✅ User/Playlist/Favorite/PlayHistory/DownloadTask/Plugin/RadioStation/Lyric/MatchQueue 表齐（服务端 schema + Android Room 同构）
- ⬜ 音频指纹实际计算（字段与匹配位已留，未接指纹库）

### 插件协议（规格 §四）
- ✅ 能力声明七项、一期 search/play/lyric/download；mv/accompaniment/radio 只声明
- 🟡 QuickJS 沙箱（独立上下文/网络代理/超时）、Cookie 只存客户端
- ✅ 垫片 axios/qs/he/cheerio 子集 + require 白名单（Node 实跑）；crypto-js 4.2.0/dayjs 1.11.13/big-integer 1.6.52 原库已 vendor 并登记接入（Node 向量实跑，待 CI 编译+真机）
- ✅ 插件管理：文件/URL 导入隔离试运行、启停、能力展示；清单同步（拉取比对/更新提示/启停双向，客户端静态、服务端接口实跑）

### 服务端接口（规格 §五）
- ✅ 多用户+角色、曲库扫描去重、转码（缓存/并发/LRU）、Range 流、下载任务、歌单收藏历史同步、Subsonic 子集、电台接口侧（目录客户端在 Android）、Web 后台（任务/插件/健康/用户/匹配队列）
- ✅ 标签提取：文件名增强解析实跑；music-metadata 可选依赖已声明（optionalDependencies），内嵌标签+封面二进制落盘 .covers 回填 cover_url 已实现，虚构音频回落路径实跑
- ⬜ music-metadata 真实音频回归（需装可选依赖+真实文件）；Docker 镜像实 build；服务端 tsc 完整类型校验（缺本地 @types/node，运行时验证覆盖）

### 客户端（规格 §六）
- 🟡 独立模式优先、连接后同步合并、不可达降级（静态）
- 🟡 六入口导航、聚合搜索归并徽标、播放器队列换源、逐字歌词+双语+伪逐字、双界面主题（经典/歌词舞台，播放页可独立选）
- 🟡 下载长按选本机/NAS、电视左栏焦点+环境模式、设置（省流/码率/睡眠/存储）、歌单详情
- ⬜ 车机布局（预留）、平板/折叠屏专项打磨

## 建仓 CI 校准清单（状态）

已完成：仓库已建（https://github.com/shanmuxin86/WuYinBuQuan，AGPL-3.0）并推送；server/android 双 CI 已绿（2026-12-16，android 首个 debug APK 在 `android-debug` artifact）；依赖版本已锁定（AGP 8.7.3/Kotlin 2.0.21/Compose BOM 2024.12.01/Media3 1.5.1/quickjs-kt 1.0.0-alpha13 等，见 docs/toolchain-upgrade.md）；固定 debug 签名已落地，debug 包可覆盖升级。

剩余（按顺序）：
1. 真机冒烟：装一个用户自备 MusicFree 插件跑搜索→播放→歌词→下载本机；LX 插件换源取链；电视盒子焦点走查；电台直播流；MV 剧院/频道、K 歌队列/打分/录音/扫码点歌/无线麦、可视化、桌面歌词、插件备份逐项过。
2. 生成并提交 Gradle Wrapper，android.yml 改 `./gradlew`；lint 基线建立后去掉 continue-on-error。
3. server tsc 完整类型校验（补 @types/node）；装 music-metadata 后真实音频标签/封面回归。
4. 服务端 Docker 实 build + NAS 部署冒烟。
5. Subsonic 真实客户端（Symfonium/音流）联调。
6. release 首发：所有者本机生成 keystore + 配 Secrets 后手动触发 release.yml（见 docs/release-signing.md）。

## 一期明确不做（规格口径，已被实际推进超越）

原口径：MV（二期）、K 歌（三期）、听歌识曲/可视化/桌面歌词（增强）不在一期。实际推进已把这些提前落地到代码层（服务端/protocol 实跑、Android CI 编译通过待真机），状态见根 README 功能状态表。听书仍单独立项，不进本项目。
