# @music-fusion/protocol

共享协议包：一期开工第一步定稿，服务端/Web 直接引用 TypeScript 类型，Android 由同一 Schema 生成 Kotlin 模型，避免三边接口漂移。

- `src/recording.ts`：统一歌曲身份 Recording / Source 与匹配键。
- `src/plugin.ts`：插件能力声明（search/play/lyric/download/mv/accompaniment/radio）与插件统一接口、宿主注入 API。
- `src/api.ts`：客户端 ↔ 服务端 API 请求/响应类型。
- `src/sync.ts`：独立模式本地数据与服务端的同步合并模型。

校验：`npx tsc --noEmit`（或 `npm run typecheck`）。
