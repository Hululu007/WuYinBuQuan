# web

独立 TypeScript SPA（播放子集 + 管理后台，与服务端同语言、直接引用 `protocol/` 类型；桌面端先用 Web 版顶替）——**工程未建**，本目录只有 `package.json` 占位。

现行 Web 交付是服务端内嵌单页（零依赖、无外部资源，逻辑在 `server/src/`，均经 Node 实跑验证）：

- `GET /`、`/admin`：管理后台（用户管理、曲库健康、匹配确认队列、插件清单、下载任务）。
- `GET /player`：Web 播放子集（曲库搜索、audio 播放、歌词同步高亮、MV 区同频播放/静音接管/退出接回）。
- `GET /mini`：迷你播放 + 桌面歌词模式（逐字高亮、快捷键、MediaSession、大字当前行可调字号）。
- `GET /karaoke/join`：扫码点歌手机页（加入房间、搜歌点歌、队列 ack/state、顶歌/删歌/切歌）。
- `GET /karaoke/mic`：手机无线麦页（getUserMedia + WebRTC 纯上行；需 HTTPS 安全上下文，局域网 http 开不了麦并明示）。

独立模式下 Web 不可用（无服务端），这是预期行为。细节见 `server/README.md`。
