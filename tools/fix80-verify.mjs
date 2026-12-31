import{readFileSync}from"node:fs";const r=p=>readFileSync(new URL(p,import.meta.url),"utf8");
const base="../android/app/src/main/java/com/musicfusion/app/";
const player=r(base+"ui/PlayerScreen.kt"),vm=r(base+"ui/viewmodel/PlayerViewModel.kt"),
mine=r(base+"ui/MineScreen.kt"),nav=r(base+"ui/AppNav.kt"),
section=r(base+"ui/DeviceConnectionSection.kt"),
store=r(base+"settings/DeviceConnectionSettingsStore.kt"),
container=r(base+"AppContainer.kt"),
manifest=r("../android/app/src/main/AndroidManifest.xml"),
g=r("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw Error(m);n++};
// 版本
ok(/0\.\d+\.\d+/.test(g),"version 0.x"); // fix82起随批递增不写死
// 歌词偏移：状态/面板/步进/范围/保存
ok(player.includes("val lyricOffsetMs: Long = 0")&&player.includes("val lyricOffsetSavedMs: Long = 0"),"offset state");
ok(player.includes("歌词同步微调")&&player.includes("歌词前进")&&player.includes("歌词后退"),"panel labels");
ok(player.includes("500L to \"0.5秒\"")&&player.includes("1_000L to \"1秒\"")&&player.includes("5_000L to \"5秒\""),"steps");
ok(player.includes("保存生效")&&player.includes("重置为 0")&&player.includes("未保存：切歌将恢复上次保存值"),"save/reset/dirty");
ok(player.includes("暂无歌词")&&player.includes("加载后可微调"),"no lyric grey hint");
ok(player.includes("ic_lyric_adjust")&&player.includes("lyricPaceOpen"),"lyric pace icon opens panel fix260");
ok(player.includes("state.lyricOffsetMs")&&player.includes("详情/全屏共用 LyricBlock"),"lyricblock applies offset");
ok(vm.includes("fun adjustLyricOffset")&&vm.includes("fun resetLyricOffset")&&vm.includes("fun saveLyricOffset"),"vm actions");
ok((vm.match(/coerceIn\(-30_000L, 30_000L\)/g)||[]).length>=2,"range +-30s");
ok(vm.includes("getLyricOffset(lyricTrackKey(track))")&&vm.includes("putLyricOffset(lyricTrackKey(track), offset)"),"per song persist");
ok(container.includes('"lyric_offset:$trackKey"'),"offset storage key");
ok(nav.includes("playerState.positionMs + playerState.lyricOffsetMs"),"desktop lyric same offset");
ok(nav.includes("onLyricOffsetAdjust")&&nav.includes("onLyricOffsetSave"),"nav wiring");
// 设备连接：第六入口顺序/搜索/子页/开关/投放
ok(mine.includes("PLAYBACK, DEVICES, BACKUP, ABOUT"),"entry order with backup fix138");
ok(mine.indexOf('Triple(SettingsPage.PLAYBACK')<mine.indexOf('Triple(SettingsPage.DEVICES')&&mine.indexOf('Triple(SettingsPage.DEVICES')<mine.indexOf('Triple(SettingsPage.ABOUT'),"home order playback<devices<about");
ok(mine.includes('"设备连接"')&&mine.includes("车载蓝牙 · 耳机音箱 · DLNA投放"),"home entry label");
ok(mine.includes('SettingsEntry("车载蓝牙", "设置 › 设备连接"')&&mine.includes('SettingsEntry("设备投放", "设置 › 设备连接"'),"search entries");
ok(mine.includes("DeviceConnectionSection("),"subpage section");
for(const t of["当前播放设备","车载蓝牙管理","连接自动播放","断开自动暂停","车载歌词同步","来电 / 导航压低音量","蓝牙耳机与音箱","设备投放（DLNA）","允许 DLNA 投放","搜索投放设备","Android Auto（规划中）","AUX / USB"])
  ok(section.includes(t),"section: "+t);
ok(section.includes("bondedDevices")&&section.includes("ACTION_BLUETOOTH_SETTINGS"),"bonded + system settings");
ok(section.includes("MediaRenderer:1")&&section.includes("239.255.255.250"),"ssdp discovery");
ok(section.includes("GET_DEVICES_OUTPUTS"),"current output device");
ok(store.includes("carAutoPlay: Boolean = true")&&store.includes("carAutoPause: Boolean = true")&&store.includes("carLyricSync: Boolean = true")&&store.includes("duckOnCallNav: Boolean = true"),"car switches default on");
ok(store.includes('"device.car_auto_play"')&&store.includes('"device.dlna_cast"'),"store keys");
ok(container.includes("deviceConnectionSettingsStore"),"container store");
ok(nav.includes("deviceConnection = deviceConnection")&&nav.includes("onDeviceConnectionChange"),"nav device wiring");
ok(manifest.includes("BLUETOOTH_CONNECT")&&manifest.includes("CHANGE_WIFI_MULTICAST_STATE"),"manifest permissions");
console.log(`fix80 verify ${n} checks ok`);
