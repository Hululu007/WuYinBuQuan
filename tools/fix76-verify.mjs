import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const client=read("../android/app/src/main/java/com/musicfusion/app/sync/JellyfinClient.kt");
const mine=read("../android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const library=read("../android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt");
const discover=read("../android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const mv=read("../android/app/src/main/java/com/musicfusion/app/ui/viewmodel/MvChannelViewModel.kt");
const nav=read("../android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const container=read("../android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
// 一套适配器接 Jellyfin+Navidrome，/jellyfin 前缀，Subsonic 后置注明
ok(client.includes("NasServerKind")&&client.includes("JELLYFIN")&&client.includes("NAVIDROME"),"kinds");
ok(client.includes('url += "/jellyfin"'),"navidrome prefix");
ok(client.includes("Subsonic 兜底后置"),"subsonic deferred note");
ok(client.includes("/Users/AuthenticateByName"),"auth endpoint");
ok(client.includes("只存 token"),"token only");
ok(!client.includes("KEY_PASSWORD")&&!client.includes("jellyfin_password"),"no password stored");
ok(client.includes("实验性 Jellyfin API"),"navidrome enable hint");
// 设置三选一表单测试连接+转码
for(const t of ["五音不全服务器","Jellyfin","Navidrome","测试连接","原画直出","320k","192k","自动补 /jellyfin","密码（只用于登录，不保存）"])
  ok(mine.includes(t)||client.includes(t),"settings "+t);
ok(mine.includes("onConnectJellyfin")&&nav.includes("jellyfinManager.connect"),"connect wiring");
// 我的 NAS 四类只读
for(const t of ["专辑","歌手","歌曲","歌单"]) ok(client.includes(`"${t}"`),"category "+t);
ok(library.includes("JellyfinNasSection")&&library.includes("只读：存 NAS / 删除 / 改标签 / 改歌单不可用"),"library readonly");
ok(nav.includes("onPlayJellyfin")&&nav.includes("playQueue(tracks, index)"),"play wiring");
// 发现搜索逐条印戳
ok(discover.includes("jellyfinResults")&&discover.includes("逐条列不合并"),"search separate");
ok(client.includes("label = config.displayName"),"stamp server name");
// 播放/歌词
ok(client.includes("/Audio/$itemId/stream")&&client.includes("/Audio/$itemId/Lyrics"),"stream+lyrics");
ok(container.includes("jellyfinManager.lyrics"),"lyric wiring");
// MV 只读，Navidrome 无视频
ok(client.includes("MusicVideo")&&client.includes("NAVIDROME) return emptyList()"),"mv readonly navidrome none");
ok(mv.includes("jellyfinMvProvider")&&nav.includes("完整直链"),"mv wiring");
ok(gradle.includes('?: "0.3.1"'),"version 0.3.1");
console.log(`fix76 verify ${n} checks ok`);
