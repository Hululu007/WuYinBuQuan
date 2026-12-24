/**
 * webdav 最小垫片（fix90）：官方示例 WebDAV 插件是 NAS 源，
 * 此前 require('webdav') 直接抛 deferred 致导入失败。
 * 覆盖 createClient(url,{username,password}) 的
 * getDirectoryContents（PROPFIND Depth:1 列目录）、
 * stat/exists（PROPFIND Depth:0）、getFileContents（GET），
 * 经宿主网络桥，Basic 认证头；不覆盖上传/删除/移动。
 */
(function (global) {
  "use strict";
  function host() {
    var h = global.__musicFusionHost;
    if (!h || typeof h.network !== "function")
      throw new Error("webdav shim: host network bridge not injected");
    return h;
  }
  function b64(s) {
    var bin = unescape(encodeURIComponent(s));
    var chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ" +
      "abcdefghijklmnopqrstuvwxyz0123456789+/";
    var out = "";
    for (var i = 0; i < bin.length; i += 3) {
      var a = bin.charCodeAt(i), b = bin.charCodeAt(i + 1),
        c = bin.charCodeAt(i + 2);
      out += chars[a >> 2] + chars[((a & 3) << 4) | (b >> 4)] +
        (isNaN(b) ? "=" : chars[((b & 15) << 2) | (c >> 6)]) +
        (isNaN(c) ? "=" : chars[c & 63]);
    }
    return out;
  }
  function tag(xml, name) {
    var m = new RegExp("<[^>]*:?" + name + "[^>]*>([^<]*)<", "i")
      .exec(xml);
    return m ? m[1].trim() : "";
  }
  function parseItems(xml, basePath) {
    var items = [];
    var blocks = xml.split(/<[^>]*:?response[\s>]/i).slice(1);
    blocks.forEach(function (block) {
      var href = decodeURIComponent(tag(block, "href"));
      if (!href) return;
      var isDir = /<[^>]*:?collection[\s/>]/i.test(block);
      var name = tag(block, "displayname") ||
        href.replace(/\/$/, "").split("/").pop();
      items.push({
        filename: href, basename: name,
        type: isDir ? "directory" : "file",
        size: parseInt(tag(block, "getcontentlength"), 10) || 0,
        lastmod: tag(block, "getlastmodified"),
        mime: tag(block, "getcontenttype"),
      });
    });
    // 首项是目录自身，列目录时去掉
    if (items.length > 1) items.shift();
    return items;
  }
  function createClient(url, options) {
    options = options || {};
    var base = String(url || "").replace(/\/$/, "");
    var headers = {};
    if (options.username)
      headers.Authorization = "Basic " +
        b64(options.username + ":" + (options.password || ""));
    function request(method, path, extra) {
      var full = /^https?:\/\//i.test(path) ? path
        : base + "/" + String(path || "").replace(/^\//, "");
      return host().network({
        method: method, url: full,
        headers: Object.assign({}, headers, extra || {}),
        body: null, timeoutMs: 20000,
      }).then(function (resp) {
        if (resp.status >= 400) {
          var e = new Error("WebDAV " + method + " " + resp.status);
          e.status = resp.status;
          throw e;
        }
        return resp;
      });
    }
    return {
      getDirectoryContents: function (path) {
        return request("PROPFIND", path || "/", { Depth: "1" })
          .then(function (r) { return parseItems(r.body || ""); });
      },
      stat: function (path) {
        return request("PROPFIND", path, { Depth: "0" })
          .then(function (r) {
            var items = parseItems(r.body || "");
            return items[0] || { filename: path, type: "file" };
          });
      },
      exists: function (path) {
        return this.stat(path).then(
          function () { return true; },
          function () { return false; });
      },
      getFileContents: function (path, opts) {
        return request("GET", path).then(function (r) {
          return opts && opts.format === "text" ? (r.body || "")
            : (r.bodyBase64 || r.body || "");
        });
      },
    };
  }
  global.__mfShims = global.__mfShims || {};
  global.__mfShims.webdav = { createClient: createClient };
})(typeof globalThis !== "undefined" ? globalThis : this);
