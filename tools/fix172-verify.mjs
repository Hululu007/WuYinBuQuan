import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.4.91"')&&read("android/app/build.gradle.kts").includes("?: 491000"),"version 0.4.91/491000");
// 胶囊通用会话
const ps=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(ps.includes("data class NowPlayingSession")&&ps.includes("enum class NowPlayingMode"),"通用NowPlaying会话");
ok(ps.includes("session: NowPlayingSession?"),"胶囊接会话");
const nav=read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("NowPlayingMode.MV")&&nav.includes('badge = "MV"'),"胶囊MV会话标识");
ok(nav.includes("NowPlayingMode.RADIO")&&nav.includes('badge = "直播"'),"胶囊电台直播标识");
ok(nav.includes("NowPlayingMode.KARAOKE")&&nav.includes("NowPlayingMode.PERFORMANCE"),"胶囊K歌/演奏会话");
ok(nav.includes("container.radioPlayer.toggle()")&&nav.includes("karaokeFullscreen = true"),"胶囊控制对应模式/点开去向");
ok(nav.includes("mvDetailState.title"),"胶囊MV标题不回退旧歌");
// 识曲多平台服务端
const srv=read("server/src/recognition.ts");
ok(srv.includes("createChainRecognitionEngine")&&srv.includes("SHAZAM_RECOGNITION_COMMAND"),"服务端Shazam主力自动切换");
ok(srv.includes("识别来源：")&&srv.includes("provider: c.provider ?? part.id"),"结果标注来源");
ok(srv.includes("providers?: RecognitionProviderStatus[]"),"平台状态接口");
ok(srv.includes("ACRCLOUD_ACCESS_KEY")&&srv.includes("AUDD_API_TOKEN"),"密钥类预留服务端配置");
ok(srv.includes('provider must be one of auto/netease/shazam/acoustid'),"指定平台校验");
ok(read("server/src/index.ts").includes("engines: recognitionEngine.engines"),"服务端引擎接线");
ok(read("docs/deploy.md").includes("ShazamIO 为 MIT")&&read("docs/deploy.md").includes("SongRec 为 GPL-3.0"),"许可证与部署说明");
// 客户端
const rec=read("android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt");
ok(rec.includes("recordWavClip(seconds = 9)")&&rec.includes("durationMs = 9_000"),"录音9秒");
ok(rec.includes("服务端还是旧版识曲"),"旧服务端提示更新");
ok(rec.includes("Shazam（实验）"),"来源标注Shazam实验");
const mine=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("识曲服务（听歌识曲用哪个平台识别）")&&mine.includes("实验通道（网易云/Shazam 非官方接口"),"设置识曲服务+实验开关");
ok(mine.includes("查看各平台状态"),"各平台状态查询");
ok(read("android/app/src/main/java/com/musicfusion/app/settings/RecognitionSettingsStore.kt").includes("experimentalEnabled: Boolean = true"),"实验通道默认开");
ok(read("docs/decisions.md").includes("fix172"),"decisions fix172");
console.log(`fix172 verify ${n} checks passed`);
