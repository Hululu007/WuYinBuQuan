#!/usr/bin/env node
/**
 * 三期 K 歌点歌队列 + 伴奏候选合并验证：编译 protocol 后断言
 * 队列加/删/顶/切/播完/重复点歌/空队列/升降调钳制（不可变语义）、
 * 候选合并去重（同源/跨插件同曲/不同版本不合并/排序）与
 * accompanimentConfidence 档位。运行：node tools/karaoke-queue-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-karaoke-queue-"));
try {
  execFileSync("npx", ["-y", "-p", "typescript@5.6", "tsc", "-p", "tsconfig.json",
    "--outDir", outDir], { cwd: protocolDir, stdio: "pipe" });
} catch (err) {
  console.error("protocol 编译失败（可能离线无 typescript 缓存）:", err.stdout?.toString() ?? err.message);
  process.exit(1);
}
const k = await import(pathToFileURL(join(outDir, "karaoke.js")).href);
rmSync(outDir, { recursive: true, force: true });

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const song = (id, recordingId, extra = {}) => ({
  id, recordingId, title: `歌${recordingId}`, artists: ["歌手"],
  enqueuedAt: "2026-12-16T12:00:00.000Z", ...extra,
});
const ids = (state) => state.items.map((i) => `${i.id}:${i.status}`);

check("空队列：切歌/播完/查询均无操作", () => {
  const empty = k.emptyKaraokeQueueState();
  assert.equal(k.currentKaraokeItem(empty), null);
  assert.equal(k.nextUpKaraokeItem(empty), null);
  assert.equal(k.skipCurrentKaraokeItem(empty), empty, "空队列切歌返回原状态");
  assert.equal(k.advanceKaraokeQueue(empty), empty, "空队列播完返回原状态");
});

check("入队：空闲即开唱，后续排队，nextUp 指向队首", () => {
  const s0 = k.emptyKaraokeQueueState();
  const r1 = k.enqueueKaraoke(s0, song("q1", "r1", { requestedBy: "阿明" }));
  assert.equal(r1.duplicate, false);
  assert.equal(r1.item.status, "playing", "空闲入队直接 playing");
  assert.equal(r1.item.vocalMode, "accompaniment", "默认纯伴奏");
  assert.equal(r1.state.currentId, "q1");
  assert.equal(s0.items.length, 0, "入参状态不被修改（不可变）");

  const r2 = k.enqueueKaraoke(r1.state, song("q2", "r2", { requestedBy: "小红" }));
  const r3 = k.enqueueKaraoke(r2.state, song("q3", "r3"));
  assert.deepEqual(ids(r3.state), ["q1:playing", "q2:queued", "q3:queued"]);
  assert.equal(k.currentKaraokeItem(r3.state).id, "q1");
  assert.equal(k.nextUpKaraokeItem(r3.state).id, "q2");
  assert.equal(r1.state.items.length, 1, "中间状态不被后续入队修改");
});

check("重复点歌：同人同歌 queued/playing 拒绝，不同人可点，唱完可重点", () => {
  let s = k.enqueueKaraoke(k.emptyKaraokeQueueState(),
    song("q1", "r1", { requestedBy: "阿明" })).state;
  s = k.enqueueKaraoke(s, song("q2", "r2", { requestedBy: "小红" })).state;

  const dupPlaying = k.enqueueKaraoke(s, song("qX", "r1", { requestedBy: "阿明" }));
  assert.equal(dupPlaying.duplicate, true, "playing 中同人同歌重复");
  assert.equal(dupPlaying.state, s, "重复返回原状态引用");
  assert.equal(dupPlaying.item.id, "q1");

  const dupQueued = k.enqueueKaraoke(s, song("qY", "r2", { requestedBy: "小红" }));
  assert.equal(dupQueued.duplicate, true, "queued 中同人同歌重复");
  assert.equal(dupQueued.item.id, "q2");

  const otherPerson = k.enqueueKaraoke(s, song("q3", "r1", { requestedBy: "小红" }));
  assert.equal(otherPerson.duplicate, false, "不同人点同歌允许各排一首");
  s = otherPerson.state;

  const sameId = k.enqueueKaraoke(s, song("q1", "r9", { requestedBy: "路人" }));
  assert.equal(sameId.duplicate, true, "id 冲突拒绝（保 id 唯一）");

  s = k.advanceKaraokeQueue(s); // q1 done，q2 playing
  const reOrder = k.enqueueKaraoke(s, song("q4", "r1", { requestedBy: "阿明" }));
  assert.equal(reOrder.duplicate, false, "done 后同人可重新点同歌");
  assert.equal(reOrder.item.status, "queued");
});

check("顶歌与删歌：顶到 queued 队首，playing 不可删", () => {
  let s = k.emptyKaraokeQueueState();
  for (const [id, rec] of [["q1", "r1"], ["q2", "r2"], ["q3", "r3"], ["q4", "r4"]]) {
    s = k.enqueueKaraoke(s, song(id, rec)).state;
  }
  const pinned = k.pinKaraokeItemToTop(s, "q4");
  assert.deepEqual(ids(pinned),
    ["q1:playing", "q4:queued", "q2:queued", "q3:queued"]);
  assert.equal(k.nextUpKaraokeItem(pinned).id, "q4");
  assert.equal(k.currentKaraokeItem(pinned).id, "q1", "顶歌不影响 playing");
  assert.equal(k.pinKaraokeItemToTop(pinned, "q4"), pinned, "已是队首无操作");
  assert.equal(k.pinKaraokeItemToTop(pinned, "q1"), pinned, "playing 不可顶");
  assert.deepEqual(ids(s),
    ["q1:playing", "q2:queued", "q3:queued", "q4:queued"], "原状态不变");

  const removed = k.removeKaraokeItem(pinned, "q2");
  assert.equal(removed.removed, true);
  assert.deepEqual(ids(removed.state), ["q1:playing", "q4:queued", "q3:queued"]);

  const removePlaying = k.removeKaraokeItem(removed.state, "q1");
  assert.equal(removePlaying.removed, false, "playing 不可删");
  assert.equal(removePlaying.state, removed.state);
  assert.equal(k.removeKaraokeItem(removed.state, "nope").removed, false);
});

check("切歌与播完：skipped/done 区分，无下一首回落空闲，历史可清", () => {
  let s = k.emptyKaraokeQueueState();
  for (const [id, rec] of [["q1", "r1"], ["q2", "r2"], ["q3", "r3"]]) {
    s = k.enqueueKaraoke(s, song(id, rec)).state;
  }
  s = k.skipCurrentKaraokeItem(s);
  assert.deepEqual(ids(s), ["q1:skipped", "q2:playing", "q3:queued"]);
  assert.equal(s.currentId, "q2");

  s = k.advanceKaraokeQueue(s);
  assert.deepEqual(ids(s), ["q1:skipped", "q2:done", "q3:playing"]);
  assert.equal(s.currentId, "q3");
  assert.equal(k.nextUpKaraokeItem(s), null);

  s = k.skipCurrentKaraokeItem(s);
  assert.deepEqual(ids(s), ["q1:skipped", "q2:done", "q3:skipped"]);
  assert.equal(s.currentId, undefined, "无下一首回落无 current");
  assert.equal(k.currentKaraokeItem(s), null);
  assert.equal(k.skipCurrentKaraokeItem(s), s, "空闲且无待唱切歌无操作");

  const cleared = k.removeKaraokeItem(s, "q2");
  assert.equal(cleared.removed, true, "done 历史可删");
  const again = k.enqueueKaraoke(cleared.state, song("q5", "r5"));
  assert.equal(again.item.status, "playing", "空闲后入队重新开唱");
  assert.equal(again.state.currentId, "q5");
});

check("无当前曲但有待唱：advance 开唱队首，新点歌不插队", () => {
  const manual = {
    items: [{
      id: "q1", recordingId: "r1", title: "歌r1", artists: ["歌手"],
      status: "queued", vocalMode: "accompaniment", keyShiftSemitones: 0,
      enqueuedAt: "2026-12-16T12:00:00.000Z",
    }],
  };
  const enqueued = k.enqueueKaraoke(manual, song("q2", "r2"));
  assert.equal(enqueued.item.status, "queued", "已有待唱时不抢唱");
  const started = k.advanceKaraokeQueue(enqueued.state);
  assert.deepEqual(ids(started), ["q1:playing", "q2:queued"]);
  assert.equal(started.currentId, "q1");
});

check("原唱/伴唱与升降调：钳制取整，仅 queued/playing 可改", () => {
  let s = k.enqueueKaraoke(k.emptyKaraokeQueueState(),
    song("q1", "r1", { keyShiftSemitones: 9 })).state;
  assert.equal(s.items[0].keyShiftSemitones, 6, "入队升降调钳制到 +6");
  s = k.enqueueKaraoke(s, song("q2", "r2")).state;

  s = k.setKaraokeVocalMode(s, "q1", "mix");
  assert.equal(k.currentKaraokeItem(s).vocalMode, "mix");
  assert.equal(k.setKaraokeVocalMode(s, "q1", "mix"), s, "值未变无操作");

  s = k.setKaraokeKeyShift(s, "q2", -99);
  assert.equal(s.items[1].keyShiftSemitones, -6, "降调钳制到 -6");
  s = k.setKaraokeKeyShift(s, "q2", 2.6);
  assert.equal(s.items[1].keyShiftSemitones, 3, "升降调取整");

  s = k.advanceKaraokeQueue(s); // q1 done
  assert.equal(k.setKaraokeVocalMode(s, "q1", "original"), s, "done 历史不可改");
  assert.equal(k.setKaraokeKeyShift(s, "q1", 1), s, "done 历史不可改调");
  assert.equal(k.setKaraokeKeyShift(s, "nope", 1), s, "不存在无操作");
});

// ---------------------------------------------------------------------------
// 伴奏候选合并去重
// ---------------------------------------------------------------------------

const cand = (candidateId, extra = {}) => ({
  candidateId, tier: "accompaniment_only", title: "晴天（伴奏）",
  artists: ["周杰伦"], durationMs: 269_000, ...extra,
});

check("候选合并：同源重复去重，组 pluginId 覆盖自报值，保留可信度高者", () => {
  const low = cand("a1", { pluginId: "spoofed", matchConfidence: 0.6 });
  const high = cand("a1", { matchConfidence: 0.9 });
  const merged = k.mergeAccompanimentCandidates([
    { pluginId: "plugin-a", candidates: [low, high] },
  ]);
  assert.equal(merged.length, 1);
  assert.equal(merged[0].matchConfidence, 0.9);
  assert.equal(merged[0].pluginId, "plugin-a", "宿主标注覆盖插件自报");
  assert.equal(low.pluginId, "spoofed", "输入候选不被修改");
});

check("候选合并：跨插件同曲判同（标题伴奏标记/歌手/时长接近）", () => {
  const merged = k.mergeAccompanimentCandidates([
    { pluginId: "plugin-a", candidates: [cand("a1", { matchConfidence: 0.8 })] },
    {
      pluginId: "plugin-b",
      candidates: [cand("b9", {
        title: "晴天 伴奏", durationMs: 270_500, matchConfidence: 0.95,
      })],
    },
  ]);
  assert.equal(merged.length, 1, "同曲伴奏跨插件只留一条");
  assert.equal(merged[0].candidateId, "b9", "保留可信度高者");
  assert.equal(merged[0].pluginId, "plugin-b");
});

check("候选合并：不同版本/不同 tier/证据不足不合并", () => {
  const base = cand("a1", { pluginId: "plugin-a", matchConfidence: 0.9 });
  const cases = [
    ["Live 版不与录音室版合并", cand("b1", { pluginId: "plugin-b", title: "晴天 Live伴奏" })],
    ["时长差过大不合并", cand("b2", { pluginId: "plugin-b", durationMs: 290_000 })],
    ["双轨与单轨功能不同不合并", cand("b3", {
      pluginId: "plugin-b", tier: "dual_track", hasVocalTrack: true,
    })],
    ["歌手不交集不合并", cand("b4", { pluginId: "plugin-b", artists: ["翻唱歌手"] })],
    ["时长未知证据不足不合并", cand("b5", { pluginId: "plugin-b", durationMs: undefined })],
    ["歌名不同不合并", cand("b6", { pluginId: "plugin-b", title: "稻香（伴奏）" })],
  ];
  for (const [name, other] of cases) {
    assert.equal(k.mergeAccompanimentCandidates([base, other]).length, 2, name);
  }
  // 容差可调：时长差 4s 缺省不合并，放宽到 5s 合并
  const diff4s = cand("b7", { pluginId: "plugin-b", durationMs: 273_000 });
  assert.equal(k.mergeAccompanimentCandidates([base, diff4s]).length, 2);
  assert.equal(
    k.mergeAccompanimentCandidates([base, diff4s], { durationToleranceMs: 5_000 }).length,
    1,
  );
});

check("候选合并排序：tier（双轨无人声降级）→可信度→时长差", () => {
  const merged = k.mergeAccompanimentCandidates([
    cand("vr", { tier: "vocal_reduction", title: "晴天", matchConfidence: 1 }),
    cand("only", { pluginId: "p1", matchConfidence: 0.5, durationDiffMs: 100 }),
    cand("dual-no-vocal", {
      pluginId: "p2", tier: "dual_track", hasVocalTrack: false,
      title: "晴天伴奏版", durationMs: 300_000, matchConfidence: 0.9,
    }),
    cand("dual", {
      pluginId: "p3", tier: "dual_track", hasVocalTrack: true,
      title: "晴天（双轨）", durationMs: 269_500, matchConfidence: 0.6,
    }),
  ]);
  assert.deepEqual(merged.map((c) => c.candidateId),
    ["dual", "dual-no-vocal", "only", "vr"],
    "双轨>双轨无人声(降二级,高可信)>单轨>降人声");
  assert.equal(k.chooseAccompanimentCandidate(merged).candidateId, "dual",
    "合并排序首位与三级选源一致");
  assert.deepEqual(k.mergeAccompanimentCandidates([]), [], "空输入空输出");
});

check("accompanimentConfidence：歌名/歌手/时长档位与封顶", () => {
  const track = { title: "晴天", artists: ["周杰伦"], durationMs: 269_000 };
  const conf = (extra) => k.accompanimentConfidence(cand("x", extra), track);

  assert.equal(conf({ durationMs: 270_000 }), 1, "歌名+歌手+时长≤2s 满分");
  assert.equal(conf({ durationMs: undefined }), 0.9, "时长未知中性分");
  assert.equal(conf({ title: "晴天 伴奏版", durationMs: 269_000 }), 1,
    "伴奏尾缀剥离后歌名相等");
  assert.equal(conf({ artists: ["翻唱歌手"], durationMs: 269_000 }), 0.5,
    "歌手不交集封顶 0.5");
  assert.equal(conf({ title: "稻香（伴奏）", durationMs: 269_000 }), 0.2,
    "歌名不沾边封顶 0.2");
  assert.equal(conf({ durationMs: 295_000 }), 0.6, "时长差>15s 封顶 0.6");
  assert.equal(conf({ title: "晴天 Live伴奏", durationMs: 269_000 }), 0.6,
    "Live 版与录音室原曲封顶 0.6");
  assert.equal(
    k.accompanimentConfidence(
      cand("x", { durationMs: undefined, durationDiffMs: -1_000 }), track),
    1, "durationDiffMs 优先于现算",
  );
});

console.log(`\nALL KARAOKE QUEUE CHECKS PASSED (${passed})`);
