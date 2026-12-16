# web

TypeScript SPA：播放子集 + 管理后台（下载任务、插件管理、曲库健康、用户、人工匹配确认队列），与服务端同语言、直接引用 `protocol/` 类型；桌面端先用 Web 版顶替。

当前为占位，SPA 工程未建。一期 Web 播放子集已先以服务端内嵌页交付（`GET /player`，见 server/README）：曲库搜索、audio 播放、歌词同步高亮；管理后台同为内嵌页（`GET /`、`/admin`）。独立模式下 Web 不可用（无服务端），这是预期行为。
