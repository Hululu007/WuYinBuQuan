#!/usr/bin/env node
/** fix52 静态断言：applicationId 定版/namespace 保留/签名 DN/内测不发 Release。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
let passed = 0;
const check = (n, c) => { assert(c, n); passed++; console.log(`ok - ${n}`); };
const gradle = read("android/app/build.gradle.kts");
check("applicationId 定版", gradle.includes('applicationId = "com.wuyinbuquan.music.android.mobile"'));
check("namespace 保持代码包名", gradle.includes('namespace = "com.musicfusion.app"'));
check("无旧 applicationId 残留", !gradle.includes('applicationId = "com.musicfusion.app"'));
const manifest = read("android/app/src/main/AndroidManifest.xml");
check("Manifest 无 provider authorities 需同步", !manifest.includes("authorities"));
check("Manifest 桌面名不变", manifest.includes('android:label="五音不全"'));
const decisions = read("docs/decisions.md");
check("decisions 记包名定版", decisions.includes("com.wuyinbuquan.music.android.mobile"));
check("decisions 记签名 DN", decisions.includes("CN=WuYinBuQuan, O=shanmuxin86, C=CN"));
check("decisions 记内测不发 Release", decisions.includes("内测阶段不自动发布 GitHub Release"));
const signing = read("docs/release-signing.md");
check("release-signing DN 定版", signing.includes('-dname "CN=WuYinBuQuan, O=shanmuxin86, C=CN"'));
check("release-signing 包名同步", signing.includes("com.wuyinbuquan.music.android.mobile"));
check("golden-paths fix52 行", read("docs/golden-paths.md").includes("fix52 待真机复测"));
console.log(`fix52 verify ${passed} checks passed`);
