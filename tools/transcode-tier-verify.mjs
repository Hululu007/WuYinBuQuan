#!/usr/bin/env node
/**
 * 客户端转码档位选择验证：编译 protocol 后断言 chooseTranscodeTier 语义。
 * 运行：node tools/transcode-tier-verify.mjs（需 npx typescript，离线时跳过编译改直读 TS 不可行则报错）
 * Android 侧 TranscodeTier.kt 为同语义镜像，改逻辑须两边同步并更新本断言。
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-tier-"));
try {
  execFileSync("npx", ["-y", "-p", "typescript@5.6", "tsc", "-p", "tsconfig.json",
    "--outDir", outDir], { cwd: protocolDir, stdio: "pipe" });
} catch (err) {
  console.error("protocol 编译失败（可能离线无 typescript 缓存）:", err.stdout?.toString() ?? err.message);
  process.exit(1);
}
const { chooseTranscodeTier, snapToLadder } = await import(
  pathToFileURL(join(outDir, "transcode-tier.js")).href
);

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };
const base = {
  network: "wifi", dataSaver: "off", source: "nas",
  sourceBitrateKbps: 900, manualBitrateKbps: null, supportsOpus: true,
};

check("本地文件永不转码", () => {
  const d = chooseTranscodeTier({ ...base, source: "local", network: "cellular_slow" });
  assert.equal(d.transcode, false);
});
check("WiFi 未省流直出保音质", () => {
  assert.equal(chooseTranscodeTier(base).transcode, false);
});
check("WiFi 开省流转 96k opus", () => {
  const d = chooseTranscodeTier({ ...base, dataSaver: "on" });
  assert.deepEqual([d.transcode, d.format, d.bitrateKbps], [true, "opus", 96]);
});
check("4G 自动省流封顶 128k", () => {
  const d = chooseTranscodeTier({ ...base, network: "cellular_4g", dataSaver: "auto" });
  assert.equal(d.bitrateKbps, 128);
});
check("弱网 64k，不支持 opus 回落 mp3", () => {
  const d = chooseTranscodeTier({ ...base, network: "cellular_slow", supportsOpus: false });
  assert.deepEqual([d.format, d.bitrateKbps], ["mp3", 64]);
});
check("源码率已低于上限不转码", () => {
  const d = chooseTranscodeTier({ ...base, network: "cellular_4g", sourceBitrateKbps: 96 });
  assert.equal(d.transcode, false);
});
check("手动档位吸附阶梯且优先于网络", () => {
  const d = chooseTranscodeTier({ ...base, manualBitrateKbps: 200 });
  assert.deepEqual([d.transcode, d.bitrateKbps], [true, 192]);
  assert.equal(snapToLadder(31), 32);
  assert.equal(snapToLadder(999), 320);
});
check("离线不转码", () => {
  assert.equal(chooseTranscodeTier({ ...base, network: "offline" }).transcode, false);
});

rmSync(outDir, { recursive: true, force: true });
console.log(`\nALL TRANSCODE-TIER CHECKS PASSED (${passed} checks)`);
