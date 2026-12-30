import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const screen=read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const queue=read("../android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const service=read("../android/app/src/main/java/com/musicfusion/app/player/PlaybackService.kt");
const vm=read("../android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const manifest=read("../android/app/src/main/AndroidManifest.xml");
const gradle=read("../android/app/build.gradle.kts");
const server=read("../server/src/index.ts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
// 1 歌词间距顶部锚定+功能框
ok(screen.includes("weight(1f)")&&screen.includes("clipToBounds()"),"lyric window fixed partition"); // fix99 弹性分区替代 minHeight
ok(screen.includes("Spacer(Modifier.height(12.dp))"),"fullscreen top anchor tightened 12dp fix258");
ok(!screen.includes("sectionSpacing * 2"),"classic gap not doubled");
ok(!screen.includes("padding(top = 10.dp)"),"no alignment hack");
ok(screen.includes("歌词不对？")&&screen.includes("搜索歌词")&&screen.includes("上传本地歌词"),"lyric tools row");
// 2 后台保活
ok(service.includes("MediaSessionService")&&service.includes("addSession"),"session service");
ok(service.includes("ForwardingPlayer")&&service.includes("COMMAND_SEEK_TO_NEXT"),"forwarding next/prev");
ok(manifest.includes(".player.PlaybackService")&&manifest.includes('android:foregroundServiceType="mediaPlayback"'),"manifest fgs");
ok(gradle.includes("media3-session"),"session dep");
ok(queue.includes("MediaMetadata")&&queue.includes("ensureStarted"),"metadata+start service");
// 3 切换取消
ok(queue.includes("playJob?.cancel()"),"cancel old resolve");
ok(vm.includes("lyricJob?.cancel()"),"cancel old lyric");
// 4 后台六菜单
for(const m of ["overview","library","sources","downloads","users","settings"])
  ok(server.includes(`data-menu="${m}"`),"menu "+m);
for(const t of ["概览","曲库","来源与插件","下载任务","用户与同步","系统设置"])
  ok(server.includes(t),"menu label "+t);
ok(server.includes("function showMenu"),"showMenu");
ok(/\?: "0\.\d+\.\d+"/.test(gradle),"version 0.x"); // fix78 起版本号随批递增，不写死
console.log(`fix77 verify ${n} checks ok`);
