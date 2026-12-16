/**
 * he 垫片（自写，P0）：HTML 实体 encode/decode 常用面。
 * 命名实体覆盖插件抓取场景常见集 + 数字/十六进制引用全覆盖；
 * 完整 HTML5 实体表不打包，实测有插件依赖冷门实体再扩表。
 */
(function (global) {
  "use strict";
  var NAMED = {
    amp: "&", lt: "<", gt: ">", quot: '"', apos: "'", nbsp: "\u00A0",
    copy: "©", reg: "®", trade: "™", hellip: "…", mdash: "—", ndash: "–",
    lsquo: "‘", rsquo: "’", ldquo: "“", rdquo: "”", laquo: "«", raquo: "»",
    middot: "·", bull: "•", deg: "°", plusmn: "±", times: "×", divide: "÷",
    frac12: "½", frac14: "¼", frac34: "¾", sup1: "¹", sup2: "²", sup3: "³",
    micro: "µ", para: "¶", sect: "§", cent: "¢", pound: "£", yen: "¥", euro: "€",
    curren: "¤", brvbar: "¦", uml: "¨", ordf: "ª", ordm: "º", iexcl: "¡", iquest: "¿",
    szlig: "ß", agrave: "à", aacute: "á", acirc: "â", atilde: "ã", auml: "ä", aring: "å",
    aelig: "æ", ccedil: "ç", egrave: "è", eacute: "é", ecirc: "ê", euml: "ë",
    igrave: "ì", iacute: "í", icirc: "î", iuml: "ï", ntilde: "ñ",
    ograve: "ò", oacute: "ó", ocirc: "ô", otilde: "õ", ouml: "ö", oslash: "ø",
    ugrave: "ù", uacute: "ú", ucirc: "û", uuml: "ü", yacute: "ý", yuml: "ÿ",
    Agrave: "À", Aacute: "Á", Acirc: "Â", Atilde: "Ã", Auml: "Ä", Aring: "Å",
    AElig: "Æ", Ccedil: "Ç", Egrave: "È", Eacute: "É", Ecirc: "Ê", Euml: "Ë",
    Ntilde: "Ñ", Ograve: "Ò", Oacute: "Ó", Ocirc: "Ô", Otilde: "Õ", Ouml: "Ö",
    Ugrave: "Ù", Uacute: "Ú", Ucirc: "Û", Uuml: "Ü", Yacute: "Ý",
    alpha: "α", beta: "β", gamma: "γ", delta: "δ", epsilon: "ε", lambda: "λ",
    mu: "μ", pi: "π", sigma: "σ", omega: "ω", Alpha: "Α", Beta: "Β",
    Gamma: "Γ", Delta: "Δ", Lambda: "Λ", Pi: "Π", Sigma: "Σ", Omega: "Ω",
    infin: "∞", ne: "≠", le: "≤", ge: "≥", approx: "≈", minus: "−",
    larr: "←", uarr: "↑", rarr: "→", darr: "↓", harr: "↔",
    spades: "♠", clubs: "♣", hearts: "♥", diams: "♦",
    check: "✓", cross: "✗", star: "★", starf: "★", phone: "☎", music: "♪",
    Tab: "\t", NewLine: "\n"
  };
  var BY_CHAR = {};
  Object.keys(NAMED).forEach(function (k) { if (!(NAMED[k] in BY_CHAR)) BY_CHAR[NAMED[k]] = k; });

  function decode(text) {
    return String(text).replace(/&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z][a-zA-Z0-9]+);?/g,
      function (whole, body) {
        if (body.charAt(0) === "#") {
          var cp = body.charAt(1) === "x" || body.charAt(1) === "X"
            ? parseInt(body.slice(2), 16) : parseInt(body.slice(1), 10);
          if (!isFinite(cp) || cp <= 0 || cp > 0x10FFFF) return whole;
          try { return String.fromCodePoint(cp); } catch (e) { return whole; }
        }
        return body in NAMED ? NAMED[body] : whole;
      });
  }

  function encode(text, options) {
    options = options || {};
    var useNamed = !!options.useNamedReferences;
    return String(text).replace(/[<>&"'\u00A0-\uFFFF]/g, function (ch) {
      if (useNamed && ch in BY_CHAR) return "&" + BY_CHAR[ch] + ";";
      if (ch === "&") return "&amp;";
      if (ch === "<") return "&lt;";
      if (ch === ">") return "&gt;";
      if (ch === '"') return "&quot;";
      if (ch === "'") return "&#39;";
      if (options.encodeEverything || ch.charCodeAt(0) >= 0xA0)
        return "&#x" + ch.codePointAt(0).toString(16).toUpperCase() + ";";
      return ch;
    });
  }

  global.__mfShims = global.__mfShims || {};
  global.__mfShims.he = { decode: decode, encode: encode, escape: encode, unescape: decode };
})(typeof globalThis !== "undefined" ? globalThis : this);
