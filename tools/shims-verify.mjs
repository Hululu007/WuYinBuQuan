#!/usr/bin/env node
/**
 * JS 垫片层 Node 回归验证（虚构 mock 插件 + mock 宿主网络）。
 * 加载顺序与 Android 宿主预加载一致：
 * qs -> he -> cheerio -> axios -> bundled-libs -> 三库源码登记 -> require
 * （三库 vendor 原库的向量断言在 tools/bundled-libs-verify.mjs，
 * 本脚本只验登记/加载接口与未登记者的明确报错）。
 * 验证：插件 require('axios'/'qs'/'he') 后 search/play 链路、params 序列化、
 * 表单编码、JSON 解析、实体解码、拦截器、错误状态、白名单拒绝、
 * crypto-js/dayjs/big-integer 登记真实原库后可加载、未登记时明确报错；
 * cheerio 子集：虚构插件解析虚构 HTML 列表页提取歌名/歌手/链接
 * （tag/class/id/attr/后代/子代/分组/each/map/attr/text/find/eq 等）、
 * 不支持选择器明确抛错、宿主 htmlSelect 桥接转调（mock）。
 * 运行：node tools/shims-verify.mjs
 */
import vm from "node:vm";
import fs from "node:fs";
import assert from "node:assert";
import path from "node:path";
import { fileURLToPath } from "node:url";

const shimsDir = path.join(path.dirname(fileURLToPath(import.meta.url)),
  "../android/app/src/main/assets/shims");

/* mock 宿主：记录请求，按 URL 返回虚构数据 */
const requests = [];
const host = {
  network: async (req) => {
    requests.push(req);
    if (req.url.startsWith("https://example.invalid/search")) {
      return { status: 200, headers: { "content-type": "application/json" },
        body: JSON.stringify({ items: [
          { id: "a1", title: "虚构 &amp; 之歌 &#8212; 现场版", artist: "歌手甲" },
        ] }) };
    }
    if (req.url.startsWith("https://example.invalid/play")) {
      return { status: 200, headers: {}, body: JSON.stringify({
        url: "https://example.invalid/audio/a1.mp3", quality: "320k" }) };
    }
    if (req.url.startsWith("https://example.invalid/missing")) {
      return { status: 404, headers: {}, body: "not found" };
    }
    throw new Error("unexpected url " + req.url);
  },
};

const sandbox = { console, setTimeout, clearTimeout, URLSearchParams, TextEncoder, atob, btoa };
sandbox.globalThis = sandbox;
sandbox.__musicFusionHost = host;
vm.createContext(sandbox);
for (const f of ["qs.js", "he.js", "cheerio.js", "axios.js", "webdav.js", "bundled-libs.js", "require.js"]) {
  vm.runInContext(fs.readFileSync(path.join(shimsDir, f), "utf8"), sandbox, { filename: f });
}

/* 虚构 MusicFree 风格插件：真实 require 三件套走 search/play */
const pluginSource = `
const axios = require('axios');
const qs = require('qs');
const he = require('he');
axios.defaults.headers.common['X-Plugin'] = 'mock';
axios.interceptors.request.use((cfg) => { cfg.headers['X-Trace'] = 't1'; return cfg; });
module.exports = {
  platform: '虚构垫片源', version: '1.0.0',
  async search(query, page) {
    const res = await axios.get('https://example.invalid/search', {
      params: { q: query, page, tags: ['a', 'b'], filter: { type: 'music' } },
    });
    return { isEnd: true, data: res.data.items.map((it) => ({
      id: it.id, title: he.decode(it.title), artist: it.artist })) };
  },
  async getMediaSource(item, quality) {
    const body = qs.stringify({ id: item.id, quality, opts: { br: 320 } });
    const res = await axios.post('https://example.invalid/play', body, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    });
    return { url: res.data.url, quality: res.data.quality };
  },
  async missing() { return axios.get('https://example.invalid/missing'); },
};`;
sandbox.module = { exports: {} };
sandbox.exports = sandbox.module.exports;
vm.runInContext(pluginSource, sandbox, { filename: "mock-plugin.js" });
const plugin = sandbox.module.exports;

const search = await plugin.search("虚构 歌", 1);
assert.equal(search.data[0].title, "虚构 & 之歌 — 现场版", "he.decode 实体解码");
const searchReq = requests[0];
assert.ok(searchReq.url.includes("q=%E8%99%9A%E6%9E%84%20%E6%AD%8C"), "params 编码: " + searchReq.url);
assert.ok(searchReq.url.includes("tags%5B%5D=a"), "params 数组 brackets: " + searchReq.url);
assert.ok(searchReq.url.includes("filter%5Btype%5D=music"), "params 嵌套: " + searchReq.url);
assert.equal(searchReq.headers["X-Plugin"], "mock", "defaults.headers 注入");
assert.equal(searchReq.headers["X-Trace"], "t1", "请求拦截器注入");
console.log("search 链路 OK:", searchReq.url);

const play = await plugin.getMediaSource(search.data[0], "standard");
assert.equal(play.url, "https://example.invalid/audio/a1.mp3");
assert.equal(requests[1].body, "id=a1&quality=standard&opts%5Bbr%5D=320", "qs 表单编码");
assert.equal(requests[1].method, "POST");
console.log("play 链路 OK:", requests[1].body);

await assert.rejects(() => plugin.missing(),
  (e) => e.isAxiosError && e.response.status === 404, "非 2xx 抛 axios 形错误");
console.log("错误状态 OK");

/* qs / he 单元面 */
const { qs, he } = sandbox.__mfShims;
assert.deepEqual(
  JSON.parse(JSON.stringify(qs.parse("a[b][0]=1&a[b][1]=2&c=x+y"))),
  { a: { b: ["1", "2"] }, c: "x y" });
assert.equal(qs.stringify({ a: [1, 2] }, { arrayFormat: "repeat" }), "a=1&a=2");
assert.equal(he.encode('<a href="x">&'), "&lt;a href=&quot;x&quot;&gt;&amp;");
assert.equal(he.decode("&#x4E2D;&#25991;"), "中文");
console.log("qs/he 单元面 OK");

/* 白名单与打包原库：三库已 vendor 进 assets/shims/bundled/，
   宿主预加载时登记源码；本沙箱同样登记真实原库后 require 应可用 */
assert.throws(() => sandbox.require("fs"), /not in the host whitelist/);
assert.equal(typeof sandbox.require("cheerio").load, "function",
  "cheerio 子集可用（不再推迟）");
assert.equal(typeof sandbox.require("webdav").createClient,
  "function", "webdav 最小垫片可用（fix90）");
for (const [name, file] of [["crypto-js", "crypto-js.js"],
                            ["dayjs", "dayjs.min.js"],
                            ["big-integer", "BigInteger.min.js"]]) {
  sandbox.__mfBundled.registerBundledSource(name,
    fs.readFileSync(path.join(shimsDir, "bundled", file), "utf8"));
}
assert.equal(sandbox.require("crypto-js").MD5("abc").toString(),
  "900150983cd24fb0d6963f7d28e17f72", "crypto-js 真实原库可加载");
assert.equal(sandbox.require("dayjs")("2026-12-16").format("YYYY-MM-DD"),
  "2026-12-16", "dayjs 真实原库可加载");
assert.equal(sandbox.require("big-integer")(2).pow(10).toString(), "1024",
  "big-integer 真实原库可加载");
/* loader 本身缺失报错覆盖：独立沙箱只装接入层+分发器、不登记，
   require 打包库名仍须明确抛 MF_BUNDLED_MISSING，不静默失败 */
{
  const bare = { console };
  bare.globalThis = bare;
  vm.createContext(bare);
  for (const f of ["bundled-libs.js", "require.js"]) {
    vm.runInContext(fs.readFileSync(path.join(shimsDir, f), "utf8"), bare,
      { filename: f });
  }
  assert.throws(() => bare.require("crypto-js"),
    (e) => e.code === "MF_BUNDLED_MISSING", "未登记者明确报错");
}
console.log("require 白名单 + 打包原库加载接口 OK");

/* cheerio 子集：虚构插件解析虚构 HTML 列表页（无桥接时纯 JS 路径） */
const plain = (v) => JSON.parse(JSON.stringify(v));
const chartHtml = `
<div id="chart" class="list-wrap">
  <h1 class="title">虚构榜单 &amp; 精选</h1>
  <ul class="songs">
    <li class="song hot" data-id="s1"><a class="name" href="/song/s1">山海 &amp; 风</a><span class="artist">林小满</span><span class="dur">3:24</span></li>
    <li class="song" data-id="s2"><a class="name" href="/song/s2">夜行列车</a><span class="artist">陈默</span><span class="dur">4:01</span></li>
    <li class="song" data-id=s3><a class="name" href='/song/s3'>纸飞机</a><span class="artist">阿棠</span><img src="/cover/s3.jpg"></li>
  </ul>
  <p class="foot">共 3 首</p>
</div>
<!-- 注释应被跳过 --><script>if (a < b) { go(); }</script>`;

sandbox.module = { exports: {} };
sandbox.exports = sandbox.module.exports;
vm.runInContext(`
const cheerio = require('cheerio');
module.exports = {
  platform: '虚构 HTML 源', version: '1.0.0',
  parseChart(html) {
    const $ = cheerio.load(html);
    const songs = [];
    $('ul.songs > li.song').each(function (i, el) {
      const $el = $(el);
      songs.push({
        id: el.attribs['data-id'],
        title: $el.find('a.name').text(),
        artist: $el.find('.artist').text(),
        url: $el.find('a.name').attr('href'),
      });
    });
    return songs;
  },
};`, sandbox, { filename: "mock-cheerio-plugin.js" });
const chartSongs = sandbox.module.exports.parseChart(chartHtml);
assert.deepEqual(plain(chartSongs), [
  { id: "s1", title: "山海 & 风", artist: "林小满", url: "/song/s1" },
  { id: "s2", title: "夜行列车", artist: "陈默", url: "/song/s2" },
  { id: "s3", title: "纸飞机", artist: "阿棠", url: "/song/s3" },
], "cheerio 插件提取歌名/歌手/链接（子代/each/find/attr/text/实体）");
console.log("cheerio 虚构插件解析 OK:", chartSongs.map((s) => s.title).join(" / "));

const cheerio = sandbox.require("cheerio");
const $ = cheerio.load(chartHtml);
assert.equal($("li").length, 3, "tag 选择器");
assert.equal($(".song.hot").length, 1, "多 class");
assert.equal($("#chart .artist").length, 3, "#id + 后代");
assert.equal($("ul.songs > li").length, 3, "子代");
assert.equal($("#chart > li").length, 0, "子代不跨层");
assert.equal($("[data-id]").length, 3, "[attr] 存在");
assert.equal($("[data-id=s2] a.name").text(), "夜行列车", "[attr=value] 无引号");
assert.equal($('[data-id="s1"]').attr("class"), "song hot", "[attr=value] 双引号");
assert.equal($("h1.title, p.foot").length, 2, "逗号分组");
assert.deepEqual(plain($("h1.title, p.foot").map((i, el) => $(el).text()).get()),
  ["虚构榜单 & 精选", "共 3 首"], "map(fn).get() + 分组文档序");
assert.equal($("li:first").attr("data-id"), "s1", ":first");
assert.equal($("li:last").attr("data-id"), "s3", ":last");
assert.equal($("li:eq(1)").attr("data-id"), "s2", ":eq(n)");
assert.equal($("li").eq(-1).attr("data-id"), "s3", "eq(-1)");
assert.equal($("li").first().find(".dur").text(), "3:24", "first + find");
assert.equal($("img").attr("src"), "/cover/s3.jpg", "void 元素 img");
assert.equal($("script").text(), "if (a < b) { go(); }", "script 原始文本不解析");
assert.equal($("li").toArray()[0].tag, "li", "toArray 元素含 tag");
assert.equal($("li").get(0).attribs["data-id"], "s1", "get(i).attribs 兼容");
assert.ok($("li:first").html().includes('href="/song/s1"'), "html() 内层序列化");
assert.ok($.html().includes('id="chart"'), "$.html() 根序列化");
assert.equal($($("li").get(1)).find(".name").text(), "夜行列车", "$(element) 包装");
console.log("cheerio 选择器子集 OK");

/* 解析容错：未闭合 li/p 隐含闭合、游离闭合忽略 */
const $loose = cheerio.load("<ul><li>一<li>二<li>三</ul></div><p>段1<p>段2");
assert.deepEqual(plain($loose("li").map((i, el) => $loose(el).text()).get()),
  ["一", "二", "三"], "未闭合 li 隐含闭合");
assert.equal($loose("p").length, 2, "未闭合 p 隐含闭合");

/* 不支持选择器/写方法：无桥接时明确抛错，不静默返回空 */
for (const sel of ["li + li", "li ~ li", '[href^="/song"]', "li:nth-child(2)",
                   "li:contains(山海)", "li:not(.hot)"]) {
  assert.throws(() => $(sel),
    (e) => e.code === "MF_CHEERIO_UNSUPPORTED", "不支持选择器抛错: " + sel);
}
assert.throws(() => $("li").append("<li>x</li>"),
  (e) => e.code === "MF_CHEERIO_UNSUPPORTED", "写方法明确抛错");
assert.throws(() => cheerio.load("<div>" + "<span>x</span>".repeat(20001) + "</div>"),
  (e) => e.code === "MF_CHEERIO_TOO_LARGE", "节点数超限抛错");
console.log("cheerio 不支持面 + 资源上限 OK");

/* 桥接转调：纯 JS 不支持且桥接存在时转调 mock htmlSelect（JSON 字符串契约） */
const bridgeCalls = [];
host.htmlSelect = (html, selector) => {
  bridgeCalls.push({ html, selector });
  if (selector.includes(":contains")) {
    return JSON.stringify([
      { tag: "li", attrs: { "data-id": "s1", class: "song hot" },
        text: "山海 & 风林小满3:24", html: '<a class="name" href="/song/s1">山海 &amp; 风</a>' },
    ]);
  }
  return JSON.stringify({ error: "mock jsoup cannot parse selector" });
};
const $bridgedDoc = cheerio.load(chartHtml);
assert.equal($bridgedDoc("li.song").length, 3, "支持的选择器仍走纯 JS");
assert.equal(bridgeCalls.length, 0, "纯 JS 支持时不转调桥接");
const bridged = $bridgedDoc("li:contains(山海)");
assert.equal(bridgeCalls.length, 1, "不支持选择器转调桥接一次");
assert.equal(bridgeCalls[0].selector, "li:contains(山海)", "桥接收到原选择器");
assert.ok(bridgeCalls[0].html.includes('id="chart"'), "桥接收到原 HTML");
assert.equal(bridged.length, 1);
assert.equal(bridged.attr("data-id"), "s1", "桥接结果 attr 可用");
assert.ok(bridged.text().includes("山海"), "桥接结果 text 可用");
assert.ok(bridged.html().includes("/song/s1"), "桥接结果 html 可用");
assert.deepEqual(plain(bridged.map((i, el) => el.attribs["data-id"]).get()),
  ["s1"], "桥接结果 map/each 面可用");
assert.throws(() => bridged.find("a"),
  (e) => e.code === "MF_CHEERIO_UNSUPPORTED", "桥接结果 find 明确不支持");
assert.throws(() => $bridgedDoc("li:bogus-pseudo"),
  (e) => e.code === "MF_CHEERIO_UNSUPPORTED" && /mock jsoup/.test(e.message),
  "桥接 error JSON 转抛明确错误");
console.log("cheerio 宿主桥接转调 OK");

console.log("ALL SHIM CHECKS PASSED");
