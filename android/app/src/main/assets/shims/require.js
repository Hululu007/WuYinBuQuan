/**
 * require 白名单分发器：沙箱注入 require(name)，只认白名单模块。
 * 预加载顺序（宿主创建插件上下文时）：qs.js -> he.js -> cheerio.js ->
 * axios.js -> bundled-libs.js（+ vendor 原库源码登记，见
 * bundled/THIRD_PARTY_NOTICES）-> require.js -> 插件脚本。
 * 白名单外抛错：插件应自带打包（MusicFree 协议约定），
 * 宿主在导入时记录 require 清单，缺垫片在插件管理页明示。
 */
(function (global) {
  "use strict";
  // cheerio 为纯 JS 子集 + 可选宿主 Jsoup 桥接（见 cheerio.js 头注释）
  var SHIM_NAMES = ["axios", "qs", "he", "cheerio"];
  var BUNDLED_NAMES = ["crypto-js", "dayjs", "big-integer"];
  // 已知但一期未提供：给明确错误而非笼统 not found，便于插件管理页提示
  var DEFERRED = {
    "webdav": "webdav is a host feature, not provided to plugins in phase 1",
  };

  function mfRequire(name) {
    if (SHIM_NAMES.indexOf(name) >= 0) {
      var mod = global.__mfShims && global.__mfShims[name];
      if (!mod) throw new Error("shim '" + name + "' not preloaded by host");
      return mod;
    }
    if (BUNDLED_NAMES.indexOf(name) >= 0) {
      if (!global.__mfBundled)
        throw new Error("bundled-libs loader not preloaded by host");
      return global.__mfBundled.loadBundled(name);
    }
    if (name in DEFERRED) {
      var e1 = new Error(DEFERRED[name]);
      e1.code = "MF_MODULE_DEFERRED";
      throw e1;
    }
    var e2 = new Error(
      "module '" + name + "' is not in the host whitelist; " +
      "plugins must bundle their own dependencies");
    e2.code = "MF_MODULE_NOT_WHITELISTED";
    throw e2;
  }
  mfRequire.whitelist = SHIM_NAMES.concat(BUNDLED_NAMES);

  global.require = mfRequire;
  global.__mfRequire = mfRequire;
})(typeof globalThis !== "undefined" ? globalThis : this);
