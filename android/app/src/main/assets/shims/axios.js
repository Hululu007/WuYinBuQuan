/**
 * axios 门面垫片（P0）：插件常用面转宿主网络接口。
 *
 * 宿主桥接契约（Kotlin 经 quickjs-kt 注入，Node 验证用 mock 同形）：
 *   globalThis.__musicFusionHost.network(request) -> Promise<response>
 *   request:  { method, url, headers: {k:v}, body: string|null, timeoutMs }
 *   response: { status, headers: {k:v}, body: string, bodyBase64?: string }
 * body 为文本；二进制响应宿主以 bodyBase64 回传，responseType:'arraybuffer'
 * 时本门面解码为 ArrayBuffer。网络收口（超时/UA/Cookie/大小上限）在宿主侧。
 *
 * 覆盖面：get/post/put/delete/head/options/request、create(defaults)、
 * defaults.headers、params（qs 序列化）、data 对象 JSON/表单编码、
 * JSON 响应自动解析、validateStatus、请求/响应拦截器（简化链）。
 * 不覆盖：取消令牌、上传下载进度、transformRequest/Response 自定义链
 * （实测有插件依赖再补，见 docs/builtin-shims.md）。
 */
(function (global) {
  "use strict";

  function host() {
    var h = global.__musicFusionHost;
    if (!h || typeof h.network !== "function")
      throw new Error("axios shim: host network bridge not injected (__musicFusionHost.network)");
    return h;
  }
  function qs() {
    var s = global.__mfShims && global.__mfShims.qs;
    if (!s) throw new Error("axios shim: qs shim must be preloaded before axios");
    return s;
  }
  function mergeHeaders(base, extra) {
    var out = {};
    [base, extra].forEach(function (src) {
      if (!src) return;
      Object.keys(src).forEach(function (k) {
        // 同名头大小写不敏感地覆盖
        Object.keys(out).forEach(function (ok) {
          if (ok.toLowerCase() === k.toLowerCase()) delete out[ok];
        });
        if (src[k] !== undefined && src[k] !== null) out[k] = String(src[k]);
      });
    });
    return out;
  }
  function hasHeader(headers, name) {
    return Object.keys(headers).some(function (k) { return k.toLowerCase() === name; });
  }
  function base64ToArrayBuffer(b64) {
    var bin = typeof atob === "function" ? atob(b64)
      : Buffer.from(b64, "base64").toString("binary");
    var bytes = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i) & 0xff;
    return bytes.buffer;
  }

  function makeInstance(defaults) {
    defaults = defaults || {};
    var interceptors = { request: [], response: [] };

    function request(config) {
      config = config || {};
      var cfg = Object.assign({}, defaults, config);
      cfg.method = (cfg.method || "get").toUpperCase();
      cfg.headers = mergeHeaders(
        mergeHeaders(defaults.headers && defaults.headers.common, defaults.headers),
        config.headers);
      delete cfg.headers.common;

      var chain = Promise.resolve(cfg);
      interceptors.request.forEach(function (fn) {
        chain = chain.then(function (c) { return fn(c) || c; });
      });
      chain = chain.then(function (c) { return dispatch(c); });
      interceptors.response.forEach(function (pair) {
        chain = chain.then(pair[0], pair[1]);
      });
      return chain;
    }

    function dispatch(cfg) {
      var url = cfg.url || "";
      if (cfg.baseURL && !/^https?:\/\//i.test(url))
        url = cfg.baseURL.replace(/\/$/, "") + "/" + url.replace(/^\//, "");
      if (cfg.params) {
        var serialized = typeof cfg.params === "string"
          ? cfg.params
          : (cfg.paramsSerializer ? cfg.paramsSerializer(cfg.params)
             : qs().stringify(cfg.params, { arrayFormat: "brackets" }));
        if (serialized) url += (url.indexOf("?") >= 0 ? "&" : "?") + serialized;
      }

      var body = null;
      var data = cfg.data;
      if (data !== undefined && data !== null) {
        if (typeof data === "string") body = data;
        else if (typeof URLSearchParams !== "undefined" && data instanceof URLSearchParams) {
          body = data.toString();
          if (!hasHeader(cfg.headers, "content-type"))
            cfg.headers["Content-Type"] = "application/x-www-form-urlencoded";
        } else if (typeof data === "object") {
          var ct = Object.keys(cfg.headers)
            .filter(function (k) { return k.toLowerCase() === "content-type"; })
            .map(function (k) { return cfg.headers[k]; })[0] || "";
          if (ct.indexOf("application/x-www-form-urlencoded") >= 0) {
            body = qs().stringify(data);
          } else {
            body = JSON.stringify(data);
            if (!ct) cfg.headers["Content-Type"] = "application/json";
          }
        } else body = String(data);
      }

      var timeoutMs = cfg.timeout || defaults.timeout || 15000;
      return host().network({
        method: cfg.method, url: url, headers: cfg.headers,
        body: body, timeoutMs: timeoutMs,
      }).then(function (resp) {
        var out = {
          status: resp.status,
          statusText: resp.statusText || "",
          headers: resp.headers || {},
          config: cfg,
          request: null,
          data: undefined,
        };
        if (cfg.responseType === "arraybuffer") {
          out.data = resp.bodyBase64 ? base64ToArrayBuffer(resp.bodyBase64)
            : new TextEncoder().encode(resp.body || "").buffer;
        } else if (cfg.responseType === "text") {
          out.data = resp.body || "";
        } else {
          var text = resp.body || "";
          try { out.data = text ? JSON.parse(text) : text; }
          catch (e) { out.data = text; }
        }
        var validate = cfg.validateStatus ||
          function (s) { return s >= 200 && s < 300; };
        if (!validate(out.status)) {
          var err = new Error("Request failed with status code " + out.status);
          err.response = out; err.config = cfg; err.isAxiosError = true;
          throw err;
        }
        return out;
      }, function (cause) {
        var err = cause instanceof Error ? cause : new Error(String(cause));
        err.config = cfg; err.isAxiosError = true;
        throw err;
      });
    }

    var instance = function (configOrUrl, maybeConfig) {
      if (typeof configOrUrl === "string")
        return request(Object.assign({}, maybeConfig, { url: configOrUrl }));
      return request(configOrUrl);
    };
    ["get", "delete", "head", "options"].forEach(function (m) {
      instance[m] = function (url, config) {
        return request(Object.assign({}, config, { method: m, url: url }));
      };
    });
    ["post", "put", "patch"].forEach(function (m) {
      instance[m] = function (url, data, config) {
        return request(Object.assign({}, config, { method: m, url: url, data: data }));
      };
    });
    instance.request = request;
    instance.create = function (d) { return makeInstance(Object.assign({}, defaults, d)); };
    instance.defaults = defaults;
    instance.interceptors = {
      request: { use: function (fn) { interceptors.request.push(fn); return interceptors.request.length - 1; } },
      response: { use: function (ok, bad) { interceptors.response.push([ok, bad]); return interceptors.response.length - 1; } },
    };
    // fix105 TS 编译插件用 axios_1.default.get（suno 实测
    // TypeError 接口不兼容）：default 自引用回实例本身
    instance.default = instance;
    instance.isAxiosError = function (e) { return !!(e && e.isAxiosError); };
    instance.all = function (ps) { return Promise.all(ps); };
    instance.spread = function (fn) { return function (arr) { return fn.apply(null, arr); }; };
    return instance;
  }

  global.__mfShims = global.__mfShims || {};
  global.__mfShims.axios = makeInstance({ headers: { common: {} } });
})(typeof globalThis !== "undefined" ? globalThis : this);
