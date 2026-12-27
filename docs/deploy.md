# 服务端部署指南（可选增强层）

五音不全的手机/平板/电视 App 不部署服务端也能用（独立模式：在线音源插件搜索播放、下载到本机、本地文件）。
服务端是**可选增强**：部署到家用 NAS 后，启用 NAS 曲库扫描播放、下载入库到 NAS、歌单/收藏/历史跨端同步、多用户与 Web 管理后台/播放页。服务端不可达时 App 自动降级独立模式。

> **没有预构建镜像，Docker 镜像也未实际 build 验证过**（部署步骤为静态核对 + compose 配置校验 `tools/compose-verify.mjs`，首次 NAS 部署请按本文逐步核对并反馈）。 目前没有发布到 Docker Hub / GHCR 等任何镜像仓库的镜像，不要去搜镜像名拉取；部署方式是把仓库放到 NAS 上**本地构建**（`docker compose up -d --build`，构建上下文为仓库根目录，镜像只拷 `server/src`，Node 24 直跑 TypeScript 源码，无编译阶段）。因此 NAS 上要放整个仓库目录（至少 `server/` 完整且其上级是仓库根），不能只拷一个 `docker-compose.yml` 单独用。

## 部署前准备

1. NAS 已装容器套件：群晖 **Container Manager**（DSM 7.2+，旧版叫 Docker 套件）、威联通 **Container Station**，或任意能跑 Docker Compose v2 的机器。
2. 把仓库目录拷到 NAS，例如群晖 `/volume1/docker/music-fusion`、威联通 `/share/Container/music-fusion`（路径随意，下文以仓库根目录为当前目录）。
3. 准备曲库目录（已有音乐共享目录即可），并确认它**可写**：下载入库写 `downloads/`、内嵌封面写 `.covers/`、转码缓存写 `.transcode-cache/`，所以曲库卷绝不能挂只读（不要加 `:ro`）。
4. 复制环境变量模板并至少改曲库路径一处：

   ```bash
   cp server/.env.example server/.env
   # 编辑 server/.env：MUSIC_DIR_HOST 改成曲库在 NAS 上的绝对路径
   #   群晖示例：MUSIC_DIR_HOST=/volume1/music
   #   威联通示例：MUSIC_DIR_HOST=/share/Music
   # 端口 8787 被占用时改 MUSIC_FUSION_PORT；建议同时设 SUBSONIC_PASSWORD（见下「建首个管理员」）
   ```

   `.env` 必须与 `docker-compose.yml` 同目录（即 `server/.env`），里面有管理员密码，不要提交到 git。

常用可调项（都在 `server/.env`，完整清单与注释见 `server/.env.example`）：

| 变量 | 默认 | 说明 |
|---|---|---|
| `MUSIC_DIR_HOST` | `server/music` | 曲库目录（NAS 绝对路径），必须可写 |
| `DATA_DIR_HOST` | `server/data` | 数据目录（SQLite 库/录音/录制），务必备份 |
| `MUSIC_FUSION_PORT` | `8787` | 对外端口（容器内固定 8787） |
| `PUID` / `PGID` | `0` / `0`（root） | 容器运行身份，建议设为曲库属主，见「权限」 |
| `TZ` | `Asia/Shanghai` | 容器时区 |
| `SUBSONIC_USER` / `SUBSONIC_PASSWORD` | 空 | 管理员引导账号，强烈建议设密码 |

## 方式一：通用 docker compose（命令行）

在仓库根目录执行：

```bash
docker compose -f server/docker-compose.yml up -d --build   # 首次构建并启动
docker compose -f server/docker-compose.yml ps              # 看状态与健康检查（healthy）
docker compose -f server/docker-compose.yml logs -f         # 看日志（启动先扫曲库，曲库大时要等一会）
```

更新代码后重新部署：`docker compose -f server/docker-compose.yml up -d --build`（数据卷与曲库卷不受影响）。

**更新服务器步骤（删除 NAS 重复、识曲新通道等新功能需要）**：①拉取/同步最新仓库代码到服务器；②按上行命令重新构建启动（或本地直跑重启进程）；③App 设置›播放›识曲服务点「查看各平台状态」确认新通道出现；④NAS 页再删重复应成功。旧服务端没有删除接口时 App 会提示「服务器版本较旧，还不支持删除，请先更新服务器」，不会假删。停止：`docker compose -f server/docker-compose.yml down`（不要加 `-v`，且本项目用的是绑定目录，数据在 `DATA_DIR_HOST`/`MUSIC_DIR_HOST` 指向的目录里，删容器不删数据）。

## 方式二：群晖 Container Manager（图形界面）

1. 把仓库目录拷到 NAS（如 `/volume1/docker/music-fusion`），按上文改好 `server/.env` 里的 `MUSIC_DIR_HOST`（群晖曲库一般是 `/volume1/<共享名>/...`；在 File Station 里右键目录看「属性」可确认真实路径，不要用 `\\NAS\music` 这类网络路径写法）。
2. 打开 **Container Manager → 项目 → 新增**，项目名填 `music-fusion`，路径选仓库里的 `server` 目录（`docker-compose.yml` 所在目录；构建上下文 `..` 会自动指向仓库根，所以仓库目录结构不能拆散）。
3. 来源选「使用现有的 docker-compose.yml」/ 上传该文件（不同 DSM 版本文案略有差异），确认后构建并启动。首次构建要拉 `node:24-alpine` 基础镜像并装 ffmpeg，需 NAS 能访问外网，耗时几分钟属正常。
4. 在「容器」列表看 `music-fusion` 是否运行、健康状态是否为 healthy；点容器看日志确认扫曲库完成（日志出现 `listening on :8787`）。
5. 图形界面改配置：改 `server/.env` 后在项目里点「操作 → 重新构建/重新启动」使新变量生效；不要在图形界面里把曲库卷改成只读。

## 方式三：威联通 Container Station（图形界面）

1. 把仓库目录拷到 NAS（如 `/share/Container/music-fusion`），改好 `server/.env` 的 `MUSIC_DIR_HOST`（威联通曲库一般是 `/share/<共享名>/...`，在 File Station 里确认真实路径）。
2. 打开 **Container Station → 应用程序（Applications）→ 创建**，名称填 `music-fusion`，把 `server/docker-compose.yml` 的内容粘贴进 YAML 编辑区（或导入该文件）。
   - **关键**：粘贴导入时构建上下文 `context: ..` 相对的是 Container Station 的项目目录，未必等于仓库根目录。若构建报找不到 `server/Dockerfile` / `server/src`，改走命令行方式（SSH 里 `docker compose -f server/docker-compose.yml up -d --build`），或把 `context` 改成仓库根目录的绝对路径（如 `/share/Container/music-fusion`）后再导入。
   - `.env` 同理：图形界面导入未必会读 `server/.env`，变量没生效时把 `MUSIC_DIR_HOST` 等直接写进 YAML 里 `${...:-默认值}` 的默认值位置，或改用命令行方式。
3. 创建后等待构建与启动（首次要拉基础镜像、装 ffmpeg），在容器列表确认运行中、健康检查 healthy，日志出现 `listening on :8787`。

## 首次启动（三种方式通用）

1. **改曲库路径**：确认 `server/.env` 的 `MUSIC_DIR_HOST` 指向真实曲库目录且可写（见上）。
2. **启动**：`docker compose -f server/docker-compose.yml up -d --build`（或图形界面启动项目）。服务端启动时先全量扫描曲库再开始监听，曲库大（上万首）时几十秒到几分钟内端口打不开属正常，看日志进度；健康检查有 60 秒启动宽限期。
3. **打开管理后台**：浏览器访问 `http://NAS_IP:8787/`（`NAS_IP` 换成 NAS 的局域网 IP，端口换成你设的 `MUSIC_FUSION_PORT`；`/admin` 是同一页面）。能看到曲目数即扫描成功；`http://NAS_IP:8787/health` 返回 JSON（含 `version`/`fix`/`commit`/`buildTime`/`trackCount`，fix181 起）可作快速探活并确认服务器已更新到哪一版；构建时传 `SERVER_COMMIT`/`SERVER_BUILD_TIME` 环境变量即自动注入提交号与构建时间。
4. **建首个管理员（二选一，务必做）**：
   - **env 引导（推荐）**：启动前在 `server/.env` 设 `SUBSONIC_USER`（不设默认 `admin`）与 `SUBSONIC_PASSWORD`（强密码），启动后该账号即管理员，在后台用它登录。之后在后台改密不会被 env 覆盖。
   - **开放模式自助创建**：没设 env 密码且库里还没有密码账号时是开放模式，后台「用户管理」区可直接创建首个管理员（强制管理员角色），创建后鉴权自动开启，刷新页面用新账号登录。
   - ⚠️ **开放模式安全警告**：开放模式下接口放行，**任何能访问该端口的人都能抢先创建管理员**。务必首次启动后立刻建号设密码；在此之前不要做端口映射、不要把端口暴露到公网。
5. **App 连接**：在 App 的服务端设置里填地址 `http://NAS_IP:8787` 与管理员（或后台新建的普通用户）账号密码，连接成功后即可浏览 NAS 曲库、把下载目标选到 NAS、跨端同步。电视/平板同理，地址填 NAS 局域网 IP（不要填 `localhost`，那是设备自己）。
6. **扫描曲库**：启动已自动扫一次；之后往曲库加了新文件，在管理后台点「扫描曲库」重新扫描（新增/变更/消失文件都会对账，消失的标不可用不删记录）。支持音频 mp3/flac/m4a/ogg/wav/aac/opus，同目录同名视频（mp4/mkv/webm/mov/m4v/ts）会作为 MV 挂到同一首歌。

## 权限（PUID/PGID）

默认容器以 root（`0:0`）运行，能写任何目录，开箱即用；代价是容器写进曲库的下载/封面/缓存文件属主是 root，在 NAS 文件管理里可能删不掉、改不了。推荐切到曲库属主身份：

1. SSH 登录 NAS，`id -u` / `id -g` 查你 NAS 账号的 uid/gid（群晖普通用户常见 1026/100，威联通常见 1000/100，以实测为准），或 `ls -ln 曲库目录` 看属主数字。
2. 在 `server/.env` 设 `PUID=<uid>`、`PGID=<gid>`，重新 `up -d`（不用重新构建）。
3. 前提是该 uid 能写数据卷与曲库卷。扫描只读已有音乐文件，写只发生在曲库的 `downloads/`、`.covers/`、`.transcode-cache/` 三个子目录与整个数据目录：
   - 之前以 root 跑过：数据目录里已有 root 属主文件，先停容器再 `chown -R <uid>:<gid> 数据目录`（数据目录小，可递归）；曲库不要整库递归 chown，只需保证上述三个子目录（不存在则预先建好并 chown）可写、曲库根目录能让该 uid 建子目录。
   - 群晖/威联通的共享目录 ACL 可能覆盖 Unix 权限：图形界面里给该账号对曲库与数据共享目录的读写权限后，再看容器日志有无 `EACCES`/`permission denied`。

实现说明：PUID/PGID 靠 compose 的 `user:` 直接以该 uid 运行，**没有** entrypoint 递归 chown（曲库大、属主是用户的，自动改属主既慢又危险），镜像也不设 `USER`（默认 root 保持旧行为兼容）。代码只读 `/app`、不依赖 HOME，任意 uid 可跑。

## 数据与备份

- **数据卷**（`DATA_DIR_HOST`，默认 `server/data`）：SQLite 数据库（曲库索引、用户、歌单/收藏/同步、下载任务——含插件请求头）、K 歌录音、电台录制、识曲片段。**务必纳入 NAS 备份/快照**；备份前先停容器（`docker compose ... stop`）或用 NAS 快照，避免拷到写一半的库。恢复 = 把备份目录放回原路径再启动。
- **曲库卷**（`MUSIC_DIR_HOST`）：音乐/MV 原文件加 `downloads/`（下载入库）、`.covers/`、`.transcode-cache/`（缓存可删，删了自动重建）。按 NAS 原有备份策略即可。
- 不要把数据目录暴露给不可信的人：下载任务的请求头（含可能的鉴权头）存在库里以便重试。

## 常见问题

**端口占用 / 启动报 `port is already allocated`**
8787 被 NAS 其他服务占用。改 `server/.env` 的 `MUSIC_FUSION_PORT` 为空闲端口（如 18787）后重新 `up -d`，后台与 App 地址里的端口同步改。容器内 8787 不用动。

**容器反复重启 / 一直 unhealthy**
先看日志：`docker compose -f server/docker-compose.yml logs --tail=100`。常见原因：曲库路径写错（日志里扫描到 0 首或目录不存在）、权限不足（`EACCES`，见「权限」）、数据目录不可写。unhealthy 本身不触发重启（健康检查只标状态），进程退出才按 `restart: unless-stopped` 重启。

**曲库扫不到歌（trackCount 为 0）**
依次查：① `MUSIC_DIR_HOST` 是否 NAS 上的真实绝对路径（群晖 `/volume1/...`、威联通 `/share/...`，不要写网络共享路径或相对路径）；② 文件扩展名是否在支持列表（mp3/flac/m4a/ogg/wav/aac/opus，视频 mp4/mkv/webm/mov/m4v/ts 作 MV）；③ 容器内看得到文件吗：`docker compose -f server/docker-compose.yml exec music-fusion ls /music`；④ 加了新文件后要在后台点「扫描曲库」（不会实时监听目录变化）。

**权限错误 / 下载入库失败 / 封面缓存写不进去**
曲库卷被挂成只读（去掉 `:ro`），或设了 PUID/PGID 但该 uid 写不了曲库子目录/数据目录。处理见「权限」一节；图省事可先把 PUID/PGID 改回 `0` 验证是不是权限问题。

**App 连不上 / 后台打不开**
① 地址填 NAS 局域网 IP + 对外端口，不要填 `localhost`/`127.0.0.1`（App 里那是手机自己）；② 手机与 NAS 是否同一局域网、访客 Wi-Fi 是否隔离；③ NAS 防火墙（群晖「控制面板 → 安全性 → 防火墙」、威联通 QuFirewall）是否放行该端口；④ 容器是否 healthy、日志是否已出现 `listening on :8787`（大曲库首次扫描未完时端口还不开）。

**想在外网访问 / 反向代理 HTTPS**
不要把 8787 直接端口映射到公网（明文 HTTP，密码与流媒体都裸奔；且部分只读接口为 Web 播放器 `<audio>` 无法带鉴权头而放行，公网暴露等于曲库公开）。要外网访问请走 NAS 的反向代理（群晖「登录门户 → 高级 → 反向代理」、威联通同类功能）或自建 Caddy/Nginx，配 HTTPS 证书与强密码，并确保已建管理员、关闭开放模式；更稳妥的是只在局域网/VPN（Tailscale、WireGuard 等）内访问。

**改了 .env 不生效**
确认改的是 `server/.env`（与 compose 文件同目录）不是仓库根目录的；改完要重新 `up -d` 重建容器（只 `restart` 不重读环境变量）；图形界面导入的项目可能不读 `.env`，见威联通一节的说明。

**转码慢 / NAS CPU 打满**
调小 `TRANSCODE_MAX_CONCURRENT`（默认 2），或客户端优先直连原文件、少用转码档位；转码缓存上限 `TRANSCODE_CACHE_MAX_MB`（默认 1024MB）按需调整。全部可调变量见 `server/.env.example`。

## 本地直跑（不用 Docker，开发调试）

Node ≥ 22.6（推荐 24）可直接跑：`cd server && MUSIC_DIR=/path/to/music DATA_DIR=./data node src/index.ts`（转码需本机装 ffmpeg）。变量口径与 `.env.example` 第二部分一致；Docker 部署时 `PORT`/`DATA_DIR`/`MUSIC_DIR` 在容器内固定，改宿主机侧变量。

## 听歌识曲多平台（fix172）

- Shazam 实验通道（免费非官方接口，可能失效）：Docker 镜像已正式装 python3+shazamio+chromaprint，仓库包装脚本 `server/tools/shazam-recognize.py`（ffmpeg 转 16k 单声道+loudnorm+去头尾静音后 ShazamIO）随镜像拷入，compose/Dockerfile 默认 `SHAZAM_RECOGNITION_COMMAND=python3 /app/tools/shazam-recognize.py {file}`、`RECOGNITION_FPCALC_COMMAND=fpcalc -json {file}`，重建镜像即生效、不再启动时重装。本地直跑需自备 python3+shazamio+ffmpeg 并设同名 env。stdout JSON 契约：`{"candidates":[{"title":"歌名","artists":["歌手"],"confidence":0.9}]}`，无结果 `{"candidates":[]}`。许可证：ShazamIO 为 MIT、SongRec 为 GPL-3.0，本仓 AGPL-3.0；服务端只以外部命令调用、不复制其代码，部署时保留各自许可证声明。客户端录音已做峰值 -3dB 增益归一化，电平过低提示靠近声源；服务端日志记时长/RMS/平台失败原因不记音频。真机复测为准，未声称已修好。
- AcoustID 兜底：`ACOUSTID_API_KEY`（只存服务端）+ `RECOGNITION_FPCALC_COMMAND`（如 `fpcalc -json {file}`）。
- 自动模式先 Shazam、未识别切 AcoustID；App 设置›播放「识曲服务」可指定平台/关实验通道。
- ACRCloud/AudD 预留 `ACRCLOUD_ACCESS_KEY`/`AUDD_API_TOKEN` 服务端 env，适配器后续接入，密钥不进 App。
- 更新服务端后重启生效；旧服务端无多平台时 App 会提示更新服务器。

## 听歌识曲通道（fix178）

自动顺序：网易云音乐（平台自带识曲接口，默认开，无需登录/key，
`NETEASE_RECOGNITION=0` 可关）→ Shazam 实验 → AcoustID。
网易云/Shazam 为非官方接口，可能随上游改版失效；ACRCloud/AudD
密钥只存服务端 env（`ACRCLOUD_ACCESS_KEY`/`AUDD_API_TOKEN`），
不进 App。服务端更新后自动部署，识曲状态在 App
设置›播放›识曲服务查看。
