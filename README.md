# 五音不全（music-fusion）

> 项目名：**五音不全**（听歌 / 看 MV / K 歌 / 收音机四类融合，第五类待定，齐全之日改名「五音齐全」）

融合听歌、MV、K 歌、收音机四类功能的自托管音乐系统。自研新项目，不 fork 现有项目；不自建版权曲库，在线内容全部由用户安装的音源插件提供（兼容 MusicFree 与 LX 两种插件格式），不做社交社区。听书不进本项目，以后单独立项。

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
| `web/` | TypeScript SPA | 播放子集 + 管理后台，与服务端同语言 |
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

## 分期

- **一期**：听歌闭环 + 电台最小集（独立模式、插件聚合搜索、逐字歌词、下载双路、服务端骨架与同步、电台目录/收藏/自定义导入）。
- **二期**：MV（剧院同频切换、插件 MV 能力、MV 下载入库、动态背景、TV 焦点）。
- **三期**：K 歌（点歌队列扫码、USB 麦先行、手机无线麦、双轨混音、升降调、打分、录音混响）。

## 开工顺序（一期）

1. `protocol/` 包定稿（插件能力声明 + 数据模型 + API 类型）——骨架已搭，类型可校验。
2. 服务端骨架：Docker、扫描去重、多用户、流式播放、Subsonic 子集。
3. Android 骨架：四入口导航（发现/曲库/电台/我的）、插件引擎、聚合搜索、播放队列、逐字歌词。
4. 下载入库双路打通 + Web 后台。
5. 电台最小集。
6. 平行：手机无线麦延迟原型验证（不阻塞一期）。

## 状态

2026-12-16 开工，一期进行中。已完成并经 Node 实跑验证（虚构数据）：

- `protocol/` 共享协议：统一歌曲身份、插件双格式适配、聚合搜索归并、同步合并、转码档位，`tsc --noEmit` 严格模式通过。
- 插件层：MusicFree/LX 双格式适配（LX 无 search，只作换源取链通道）、JS 垫片（axios/qs/he + require 白名单）、QuickJS 引擎静态实现。
- `server/` 最小可跑版：扫描去重、Range 流式播放、Subsonic 子集、下载入库任务、连接同步（LWW/歌单并集/墓碑）、转码（缓存+并发上限+LRU 容量清理）、歌词接口、封面接口 `/api/cover/:recordingId`、Web 管理后台。
- `android/` 静态代码：六入口导航（发现/曲库/MV/K歌/电台/我的；MV 频道页候选选择与下载入库、K 歌点歌队列/双轨播放/麦克风打分/录音混响/host 信令扫码点歌）、双界面主题（经典 MusicFree 风 / 歌词舞台 Folia 风，播放页可独立选）、Room 本地库、本地扫描、本机下载、封面 Coil 加载 + Palette 取色、转码档位接播放队列选源、电台录制 UI、可视化真实数据接线（播放器音频会话 + RECORD_AUDIO 权限，舞台频谱条与独立全屏窗口共用数据源）、桌面悬浮歌词骨架（迷你条开关、悬浮窗权限引导、拖动移位）。**未编译验证**（本机无 SDK，建仓后 CI 首跑校准依赖版本与 API）。
- 三期 K 歌推进中：点歌队列/伴奏候选合并/双轨播放/麦克风打分管线/录音混响/无线麦信令+扫码点歌手机页/标准音高参考行生成与参考轨离线分析（人声 PCM 批量基频估计）已落地（protocol/服务端 Node 实跑、Android 静态）；Android host 信令客户端（建房、zxing 二维码、轮询收 queue 信令执行点歌回 ack/state 广播）静态接线完成，WebRTC host 本体（WebRtcMicHost）静态接线完成、真机扫码联调待 CI/真机。电台定时录制（服务端接口实跑 + 客户端 UI 静态接线）、听歌识曲骨架（引擎可插拔、未配置明示不伪造）、可视化引擎纯逻辑已落地；Web 迷你播放页 + 桌面歌词模式（GET /mini，逐字高亮/快捷键/MediaSession）已实跑验证。
- 插件备份导出/导入（2026-12-16）：「我的」页一键导出单个 JSON 备份（全部插件脚本全文 + 元数据 + 启停状态，SAF 选保存位置，文件名带日期）、重装/换机后一键导入恢复（逐个隔离试运行，新增/覆盖/失败明细回显）；备份绝不含 plugin_kv 的 Cookie/账号配置，恢复后需登录的插件重新配置；无插件时导出明示不写空文件。Node 镜像验证 `tools/plugin-backup-verify.mjs` 通过，Android 侧静态接线待 CI 编译。
- CI 预备：`.github/workflows/android.yml`（Gradle 构建 + lint 占位；暂无 Gradle Wrapper，CI 用 setup-gradle 8.9，首跑后生成并提交 wrapper）、`server.yml`（protocol 类型校验 + 全部验证脚本）。
- GitHub 仓库未建（账号与许可证待定）。打包盘点（149 文件/约 1.8 MB/无敏感项/无需 LFS）、.gitignore 核对与推送步骤见 `docs/publish-guide.md`；一期逐项状态与建仓 CI 校准清单见 `docs/phase1-checklist.md`。

## 验证脚本（tools/，Node 直跑）

| 脚本 | 覆盖 |
|---|---|
| `plugin-verify.mjs` | 双格式 mock 插件 search/play/lyric 调用链 |
| `plugin-backup-verify.mjs` | 插件备份 JSON 组装/解析/校验（往返一致、坏 JSON/错标识/版本不支持/缺脚本明确报错、停用状态保留、plugin_kv/Cookie 不进备份、恢复新增/覆盖/失败不中断） |
| `shims-verify.mjs` | axios/qs/he 垫片 + require 白名单 |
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
| `karaoke-verify.mjs` | 三期 K 歌音高检测（自相关基频 mock 信号）、伴奏三级策略与打分纯逻辑 |
| `web-mv-verify.mjs` | Web 播放页 MV 子集（/api/mv 列表、进度对齐/漂移校正标记、stream Range） |
| `karaoke-queue-verify.mjs` | 三期 K 歌点歌队列（加/删/顶/切/播完/重复点歌）、伴奏候选合并去重与可信度 |
| `karaoke-scoring-verify.mjs` | 三期 K 歌打分管线（增量逐句结算/延迟校准/中值平滑）、双轨漂移与原唱/跟唱/伴唱音量 |
| `karaoke-signaling-verify.mjs` | 三期 K 歌无线麦信令（建房/加入/转发隔离/满员/过期） |
| `karaoke-reference-verify.mjs` | 三期 K 歌标准音高参考行生成（逐字词窗采样/插值/覆盖率）、双行歌词对齐、扫码点歌 queue 信令契约、录音混响参数 |
| `karaoke-join-verify.mjs` | 三期 K 歌扫码点歌手机页（/karaoke/join 标记/接线、加入/搜歌/queue 信令往返隔离） |
| `karaoke-recordings-verify.mjs` | 三期 K 歌录音管理接口（上传/列表/Range 流/PATCH/删除、鉴权隔离/admin） |
| `karaoke-reference-track-verify.mjs` | 三期 K 歌参考音高轨离线分析（人声 PCM 批量 estimatePitch、倍频折叠/中值/缺口插值、参考行集成打分） |
| `radio-recordings-verify.mjs` | 电台定时录制接口（立即/定时录流、ICY 去交织、PLS 解析、HLS 明确失败、并发/大小上限、重启恢复、鉴权隔离） |
| `visualizer-verify.mjs` | 增强项可视化引擎纯逻辑（FFT 幅度对数频带分箱、dB 归一化、平滑/峰值保持衰落、波形包络/电平、坏输入回落） |
| `recognition-verify.mjs` | 听歌识曲骨架（未配置落 unconfigured 明示不伪造、mock 引擎虚构标注、radio 当前曲共用链、非法/超限、鉴权隔离/admin、删除清理、重启恢复、protocol 纯逻辑） |
| `mini-player-verify.mjs` | Web 迷你播放页 + 桌面歌词模式（/mini 标记/接线/快捷键/MediaSession、无外部资源、脚本可编译、HEAD、/player 与 /admin 入口、stream Range、逐字歌词回读） |
| `compose-verify.mjs` | 部署配置静态校验（compose 结构/变量默认值/健康检查/曲库卷可写、.env.example 覆盖代码 env、deploy 文档关键词；不实 build Docker） |
| `lyric-adapters-verify.mjs` | protocol 歌词适配（LRC offset/多时间戳/增强标签、译文最近对齐、行归一化、lxlyric 挂 tlyric；与 Android 同语义） |
| `accompaniment-pcm-verify.mjs` | 伴奏 PCM 转换镜像（PCM16/Float 下混、44.1k→48k 重采样、不支持编码拒绝） |

全部脚本：`for f in tools/*-verify.mjs; do node "$f"; done`（转码类需 ffmpeg，缺失时退化断言）。
