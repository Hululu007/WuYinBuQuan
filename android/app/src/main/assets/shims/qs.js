/**
 * qs 垫片（自写，P0）：stringify/parse 常用面。
 * 支持嵌套对象 a[b]=1、数组 arrayFormat: indices|brackets|repeat|comma、
 * allowDots、encode/decode 开关、depth 上限。不追求与原库全兼容。
 */
(function (global) {
  "use strict";
  function enc(s) { return encodeURIComponent(String(s)); }
  function dec(s) { try { return decodeURIComponent(String(s).replace(/\+/g, " ")); } catch (e) { return String(s); } }

  function stringify(obj, options) {
    options = options || {};
    if (!obj || typeof obj !== "object") return "";
    var arrayFormat = options.arrayFormat || "indices";
    var allowDots = !!options.allowDots;
    var encode = options.encode === false ? function (s) { return String(s); } : enc;
    var pairs = [];
    function keyJoin(prefix, key) {
      if (!prefix) return key;
      return allowDots ? prefix + "." + key : prefix + "[" + key + "]";
    }
    function walk(value, prefix) {
      if (value === null || value === undefined) {
        if (options.skipNulls) return;
        pairs.push(encode(prefix) + "=");
        return;
      }
      if (Array.isArray(value)) {
        if (arrayFormat === "comma") {
          pairs.push(encode(prefix) + "=" + value.map(function (v) { return encode(v); }).join(","));
        } else {
          value.forEach(function (v, i) {
            var k = arrayFormat === "brackets" ? prefix + "[]"
              : arrayFormat === "repeat" ? prefix
              : keyJoin(prefix, String(i));
            walk(v, k);
          });
        }
        return;
      }
      if (typeof value === "object") {
        Object.keys(value).forEach(function (k) { walk(value[k], keyJoin(prefix, k)); });
        return;
      }
      pairs.push(encode(prefix) + "=" + encode(value));
    }
    Object.keys(obj).forEach(function (k) { walk(obj[k], k); });
    var out = pairs.join("&");
    return options.addQueryPrefix && out ? "?" + out : out;
  }

  function parse(str, options) {
    options = options || {};
    var depth = options.depth == null ? 5 : options.depth;
    var allowDots = !!options.allowDots;
    var result = {};
    if (!str) return result;
    if (str.charAt(0) === "?") str = str.slice(1);
    str.split("&").forEach(function (pair) {
      if (!pair) return;
      var eq = pair.indexOf("=");
      var rawKey = eq < 0 ? pair : pair.slice(0, eq);
      var value = eq < 0 ? "" : dec(pair.slice(eq + 1));
      var key = dec(rawKey);
      var parts;
      if (allowDots) parts = key.split(".");
      else {
        parts = [];
        var m = key.match(/^([^\[]+)((?:\[[^\]]*\])*)$/);
        if (m) {
          parts.push(m[1]);
          var re = /\[([^\]]*)\]/g, mm;
          while ((mm = re.exec(m[2])) !== null) parts.push(mm[1]);
        } else parts.push(key);
      }
      assign(result, parts.slice(0, depth + 1), value);
    });
    return result;
  }

  function assign(target, parts, value) {
    var key = parts[0];
    if (parts.length === 1) {
      if (key === "") { if (Array.isArray(target)) target.push(value); return; }
      if (target[key] === undefined) target[key] = value;
      else if (Array.isArray(target[key])) target[key].push(value);
      else target[key] = [target[key], value];
      return;
    }
    var nextIsArray = parts[1] === "" || /^\d+$/.test(parts[1]);
    if (key === "" && Array.isArray(target)) {
      var child = nextIsArray ? [] : {};
      target.push(child);
      assign(child, parts.slice(1), value);
      return;
    }
    if (target[key] === undefined || typeof target[key] !== "object")
      target[key] = nextIsArray ? [] : {};
    assign(target[key], parts.slice(1), value);
  }

  global.__mfShims = global.__mfShims || {};
  global.__mfShims.qs = { stringify: stringify, parse: parse };
})(typeof globalThis !== "undefined" ? globalThis : this);
