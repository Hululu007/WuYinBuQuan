// MV 候选一键操作 + 本地/NAS 双下载静态断言
import { readFileSync } from "node:fs";
import assert from "node:assert";
const base = new URL("../android/app/src/main/java/com/musicfusion/app/", import.meta.url);
const read = (p) => readFileSync(new URL(p, base), "utf8");
let n = 0;
const check = (name, cond) => { assert(cond, name); console.log("ok -", name); n++; };

const screen = read("ui/MvChannelScreen.kt");
check("候选行内播放+下载下拉菜单", screen.includes('"播放 MV"') &&
  screen.includes("DropdownMenu") &&
  screen.includes('"下载到本地（离线）"') &&
  screen.includes('"下载到 NAS 服务器"') &&
  screen.includes("下载到 NAS 服务器（未连接）"));
check("无二次单候选弹窗", !screen.includes("MvCandidatePickerDialog") &&
  !screen.includes("pickerFor"));
check("本机 MV 离线列表", screen.includes("本机 MV（离线）") &&
  screen.includes("onPlayLocal"));

const nav = read("ui/AppNav.kt");
check("本地/NAS 双路分发", nav.includes("onDownloadLocal") &&
  nav.includes("onDownloadNas") && nav.includes("isMv = true"));
check("本地 MV 文件 URI 播放", nav.includes("toURI().toString()"));

const dl = read("download/LocalDownload.kt");
check("device_mv 任务与视频扩展名", dl.includes('"device_mv"') &&
  dl.includes("VIDEO_EXTS"));
const lib = read("library/LocalLibrary.kt");
check("MV 落 kind=mv 来源", lib.includes('if (request.isMv) "mv"'));
const vm = read("ui/viewmodel/MvChannelViewModel.kt");
check("VM 观察本机 MV", vm.includes("observeMvSources()"));
const discover = read("ui/DiscoverScreen.kt");
check("发现页 MV 本地下载选项", discover.includes("下载 MV 到本地（离线）"));

console.log(`mv-local-download-verify: ${n} checks passed`);
