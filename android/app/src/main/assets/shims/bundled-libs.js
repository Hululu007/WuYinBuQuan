/**
 * 打包原库接入层：crypto-js / dayjs / big-integer（P0/P1，纯 JS 原库）。
 *
 * 策略（docs/builtin-shims.md）：不自写、不 vendor 进本仓库大文件；
 * 构建期由 Gradle 任务从 npm 固定版本下载浏览器构建，放入
 * assets/shims/bundled/<name>.js 并记录版本与许可证，随 App 发布：
 *   crypto-js   4.2.0   MIT   crypto-js/crypto-js.js（UMD 构建）
 *   dayjs       1.11.x  MIT   dayjs/dayjs.min.js（核心构建；utc 等扩展实测再补）
 *   big-integer 1.6.x   MIT   big-integer/BigInteger.min.js（P1）
 * 宿主创建插件上下文时按序预加载：qs/he/cheerio/axios 门面 -> bundled 原库源码
 * （以 registerBundledSource 登记）-> require 分发器 -> 插件脚本。
 * 原库为 UMD/CommonJS 构建时以 module/exports 垫片求值后取 exports；
 * 全局构建（如 dayjs）取其全局名。未打包时 require 该模块抛明确错误，
 * 插件管理页据 require 清单明示「缺失模块」，不静默失败。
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
