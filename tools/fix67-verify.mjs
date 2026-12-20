import { readFileSync } from "node:fs";
const yml = readFileSync(new URL("../.github/workflows/android.yml", import.meta.url), "utf8");
const gradle = readFileSync(new URL("../android/app/build.gradle.kts", import.meta.url), "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
// artifact 名不再写死 android-debug
ok(!yml.includes("name: android-debug"), "artifact name not hardcoded");
// 从 build.gradle.kts 动态读 versionName
ok(yml.includes("app/build.gradle.kts"), "reads version from build.gradle.kts");
ok(yml.includes("VERSION_NAME"), "VERSION_NAME env takes precedence");
ok(yml.includes('echo "name=wuyinbuquan-${version}-debug"'), "artifact name wuyinbuquan-<version>-debug");
ok(yml.includes("name: ${{ steps.artifact.outputs.name }}"), "upload uses resolved name");
// 与 APK 名口径一致：archivesName 带 versionName
ok(gradle.includes('archivesName.set("wuyinbuquan-$appVersionName")'), "apk archivesName carries version");
console.log(`fix67 verify ${n} checks ok`);
