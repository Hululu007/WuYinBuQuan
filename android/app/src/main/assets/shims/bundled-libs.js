/**
 * 打包原库接入层：crypto-js / dayjs / big-integer（P0/P1，纯 JS 原库）。
 *
 * 策略（docs/builtin-shims.md）：不自写，原库未修改 vendor 进仓库
 * assets/shims/bundled/ 随 App 发布（原计划构建期 Gradle 从 npm 下载，
 * 已改为 vendor 固定版本：构建期联网多一个失败点，CI 已有 Maven
 * Central 429 前例，vendor 更可复现）：
 *   crypto-js   4.2.0    MIT        bundled/crypto-js.js（UMD 构建）
 *   dayjs       1.11.13  MIT        bundled/dayjs.min.js（核心构建；utc 等扩展实测再补）
 *   big-integer 1.6.52   Unlicense  bundled/BigInteger.min.js（P1）
 * 版本/来源/integrity/许可证全文见 bundled/THIRD_PARTY_NOTICES，
 * 原库代码不改，包装逻辑只在本文件与宿主侧。
 * 宿主创建插件上下文时按序预加载：qs/he/cheerio/axios 门面 ->
 * 本接入层 -> 三库源码以 registerBundledSource 登记（只登记字符串，
 * 不求值）-> require 分发器 -> 插件脚本。插件首次 require 某库时
 * loadBundled 才以 module/exports 垫片经 new Function 求值取
 * exports（三库均走 CommonJS 分支），结果按上下文缓存、源码随即
 * 释放；全局构建兜底取 GLOBAL_NAMES。未登记者 require 时抛
 * MF_BUNDLED_MISSING 明确错误，不静默失败（正常构建三库均已登记）。
 * Node 回归：tools/bundled-libs-verify.mjs。
 */
(function (global) {
  "use strict";
  var registry = {};   // name -> { source } | { module }
  var cache = {};

  function registerBundledSource(name, source) {
    registry[name] = { source: String(source) };
    delete cache[name];
  }
  function registerBundledModule(name, mod) {
    registry[name] = { module: mod };
    delete cache[name];
  }
  function isBundled(name) { return name in registry; }

  var GLOBAL_NAMES = { "dayjs": "dayjs", "crypto-js": "CryptoJS", "big-integer": "bigInt" };

  function loadBundled(name) {
    if (name in cache) return cache[name];
    var entry = registry[name];
    if (!entry) {
      var err = new Error(
        "module '" + name + "' is a bundled library but was not packaged " +
        "into this build (see assets/shims/bundled-libs.js)");
      err.code = "MF_BUNDLED_MISSING";
      throw err;
    }
    var mod;
    if ("module" in entry) {
      mod = entry.module;
    } else {
      var moduleObj = { exports: {} };
      var fn = new Function("module", "exports", "globalThis", entry.source);
      fn(moduleObj, moduleObj.exports, global);
      mod = moduleObj.exports;
      if ((mod === undefined || mod === null ||
           (typeof mod === "object" && Object.keys(mod).length === 0)) &&
          GLOBAL_NAMES[name] && global[GLOBAL_NAMES[name]] !== undefined) {
        mod = global[GLOBAL_NAMES[name]];
      }
    }
    cache[name] = mod;
    // 加载成功后释放源码字符串（crypto-js 约 219KB），只留缓存模块；
    // 重新登记会整体替换 entry，不受影响。求值抛错时保留源码可重试。
    if ("source" in entry) delete entry.source;
    return mod;
  }

  global.__mfBundled = {
    registerBundledSource: registerBundledSource,
    registerBundledModule: registerBundledModule,
    isBundled: isBundled,
    loadBundled: loadBundled,
    BUNDLED_NAMES: Object.keys(GLOBAL_NAMES),
  };
})(typeof globalThis !== "undefined" ? globalThis : this);
