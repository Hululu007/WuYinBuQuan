/**
 * cheerio 垫片子集（P1，纯 JS 门面 + 可选宿主 Jsoup 桥接）。
 *
 * 路径（docs/builtin-shims.md）：原库依赖 parse5 等 Node 生态，QuickJS 内
 * 不跑完整 cheerio。本垫片自写容错 HTML 解析器 + 常用选择器子集，
 * Node 与 QuickJS 都能跑（ES2019 左右语法、无 Node API）；纯 JS 选择器
 * 不支持且宿主桥接存在时，才转调宿主 Jsoup：
 *   globalThis.__musicFusionHost.htmlSelect(html, selector)
 *     -> JSON 字符串：[{tag, attrs, text, html}] 或 {"error": "..."}
 * 桥接结果包装成集合（text/html/attr/each/map/eq 等可用），但没有真实
 * DOM 树，find/children/parent/next/prev 明确抛错，不静默返回空。
 *
 * 覆盖面：
 *   cheerio.load(html) -> $；$(selector) / $(element) / $(selector, context)
 *   选择器：tag、*、.class、#id、[attr]、[attr=value]（引号可选）、
 *     后代（空格）、子代（>）、逗号分组、:first / :last / :eq(n)
 *     （位置伪类作用于该步匹配集，jQuery/cheerio 语义）
 *   集合：text()、html()、attr(name)、each(fn)、map(fn).get()、find(sel)、
 *     first()/last()/eq(n)/slice()、filter()/not()/is()/hasClass()、
 *     children()/parent()/next()/prev()、length、get()/toArray()
 *     （元素对象含 tag/name/tagName 与 attrs/attribs 同引用、children、parent）
 *   $.html() / $.html(selector|element) / $.root()
 * 不覆盖（抛 code=MF_CHEERIO_UNSUPPORTED，不静默）：
 *   相邻/兄弟组合器（+ ~）、属性运算符（~= ^= $= *= |= !=）、
 *   :nth-child/:contains/:not/:has 等其它伪类（有桥接时转调 Jsoup）、
 *   DOM 写方法（append/remove/css/val/attr 写/text 写等）、$(html) 建节点。
 * 解析容错：注释/DOCTYPE/PI 跳过、void 元素、script/style 原始文本、
 *   title/textarea 实体解码、li/p/tr/td/option 等隐含闭合、未闭合标签
 *   EOF 收尾、游离闭合标签忽略、实体解码复用 he 垫片（未加载时内置基本集）。
 * 与真 cheerio 的已知差异：不自动补 html/head/body 包裹（片段就是片段）、
 *   自闭合斜杠对非 void 元素按 HTML 规范忽略（SVG 常见标签除外）、
 *   text() 不做空白归一（桥接路径的 Jsoup text() 会归一，两边可能不同）。
 * 资源上限：HTML 长度与节点数各有上限（见下），超限抛 MF_CHEERIO_TOO_LARGE。
 * 预加载顺序：qs -> he -> cheerio -> axios -> bundled-libs -> require。
 */
(function (global) {
  "use strict";

  var MAX_NODES = 20000;
  var MAX_HTML_CHARS = 5000000;

  var VOID_TAGS = {};
  ("area base br col embed hr img input link meta param source track wbr")
    .split(" ").forEach(function (t) { VOID_TAGS[t] = true; });
  // 内联 SVG 里自闭合有意义的常见标签（HTML 规范下其余非 void 忽略斜杠）
  var SELF_CLOSING_TAGS = {};
  ("path circle rect line polyline polygon ellipse use stop")
    .split(" ").forEach(function (t) { SELF_CLOSING_TAGS[t] = true; });
  var RAW_TEXT_TAGS = { script: true, style: true };      // 内容不解析、不解实体
  var RCDATA_TAGS = { title: true, textarea: true };      // 内容不解析、解实体
  // 打开新标签时隐含闭合的当前栈顶标签（基本集，够列表/表格/段落抓取）
  var IMPLIED_CLOSE = {
    li: { li: true },
    p: { p: true },
    div: { p: true }, ul: { p: true }, ol: { p: true }, table: { p: true },
    h1: { p: true }, h2: { p: true }, h3: { p: true },
    h4: { p: true }, h5: { p: true }, h6: { p: true },
    blockquote: { p: true }, pre: { p: true }, section: { p: true },
    article: { p: true }, header: { p: true }, footer: { p: true },
    tr: { tr: true, td: true, th: true },
    td: { td: true, th: true }, th: { td: true, th: true },
    thead: { td: true, th: true, tr: true },
    tbody: { td: true, th: true, tr: true, thead: true },
    tfoot: { td: true, th: true, tr: true, tbody: true },
    option: { option: true },
    dt: { dt: true, dd: true }, dd: { dt: true, dd: true },
    body: { head: true },
  };

  function unsupported(message) {
    var e = new Error("cheerio subset: " + message);
    e.code = "MF_CHEERIO_UNSUPPORTED";
    return e;
  }
  function tooLarge(message) {
    var e = new Error("cheerio subset: " + message);
    e.code = "MF_CHEERIO_TOO_LARGE";
    return e;
  }

  /* ---------- 实体解码（复用 he 垫片，否则内置基本集） ---------- */
  var BASIC_ENTITIES = {
    amp: "&", lt: "<", gt: ">", quot: '"', apos: "'", nbsp: "\u00A0",
  };
  function decodeEntities(text) {
    if (text.indexOf("&") < 0) return text;
    var he = global.__mfShims && global.__mfShims.he;
    if (he && typeof he.decode === "function") return he.decode(text);
    return text.replace(/&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z][a-zA-Z0-9]+);?/g,
      function (whole, body) {
        if (body.charAt(0) === "#") {
          var cp = body.charAt(1) === "x" || body.charAt(1) === "X"
            ? parseInt(body.slice(2), 16) : parseInt(body.slice(1), 10);
          if (!isFinite(cp) || cp <= 0 || cp > 0x10FFFF) return whole;
          try { return String.fromCodePoint(cp); } catch (e) { return whole; }
        }
        return body in BASIC_ENTITIES ? BASIC_ENTITIES[body] : whole;
      });
  }
  function escapeText(s) {
    return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
  }
  function escapeAttr(s) {
    return s.replace(/&/g, "&amp;").replace(/"/g, "&quot;");
  }

  /* ---------- HTML 解析（容错，迭代实现防深嵌套爆栈） ---------- */
  function parseHtml(html) {
    if (html.length > MAX_HTML_CHARS)
      throw tooLarge("html length " + html.length + " exceeds limit " + MAX_HTML_CHARS);
    var root = { type: "root", tag: "#root", name: "#root", tagName: "#root",
      attrs: {}, attribs: {}, children: [], parent: null, _order: -1 };
    root.attribs = root.attrs;
    var stack = [root];
    var nodeCount = 0;
    var order = 0;

    function countNode() {
      nodeCount++;
      if (nodeCount > MAX_NODES)
        throw tooLarge("node count exceeds limit " + MAX_NODES);
    }
    function top() { return stack[stack.length - 1]; }
    function addText(raw, decode) {
      if (!raw) return;
      var data = decode === false ? raw : decodeEntities(raw);
      if (!data) return;
      var parent = top();
      var last = parent.children[parent.children.length - 1];
      if (last && last.type === "text") { last.data += data; return; }
      countNode();
      parent.children.push({ type: "text", data: data, parent: parent });
    }
    function addElement(tag, attrs) {
      var closers = IMPLIED_CLOSE[tag];
      if (closers) {
        while (stack.length > 1 && closers[top().tag]) stack.pop();
      }
      countNode();
      var el = { type: "tag", tag: tag, name: tag, tagName: tag,
        attrs: attrs, attribs: attrs, children: [], parent: top(),
        _order: order++ };
      top().children.push(el);
      return el;
    }

    var s = html;
    var n = s.length;
    var lower = null; // 原始文本闭合查找时才建小写副本
    var i = 0;
    while (i < n) {
      var lt = s.indexOf("<", i);
      if (lt < 0) { addText(s.slice(i)); break; }
      if (lt > i) addText(s.slice(i, lt));
      var c1 = s.charAt(lt + 1);

      if (/[a-zA-Z]/.test(c1)) {
        /* 开标签 */
        var j = lt + 1;
        var nameStart = j;
        while (j < n && /[a-zA-Z0-9:-]/.test(s.charAt(j))) j++;
        var tag = s.slice(nameStart, j).toLowerCase();
        var attrs = {};
        var selfClosing = false;
        while (j < n) {
          while (j < n && /\s/.test(s.charAt(j))) j++;
          if (j >= n) break;
          var ch = s.charAt(j);
          if (ch === ">") { j++; break; }
          if (ch === "/" && s.charAt(j + 1) === ">") {
            selfClosing = true; j += 2; break;
          }
          if (ch === "/") { j++; continue; }
          var aStart = j;
          while (j < n && !/[\s=\/>]/.test(s.charAt(j))) j++;
          var attrName = s.slice(aStart, j).toLowerCase();
          while (j < n && /\s/.test(s.charAt(j))) j++;
          var attrValue = "";
          if (s.charAt(j) === "=") {
            j++;
            while (j < n && /\s/.test(s.charAt(j))) j++;
            var q = s.charAt(j);
            if (q === '"' || q === "'") {
              var endQ = s.indexOf(q, j + 1);
              if (endQ < 0) { attrValue = s.slice(j + 1); j = n; }
              else { attrValue = s.slice(j + 1, endQ); j = endQ + 1; }
            } else {
              var vStart = j;
              while (j < n && !/[\s>]/.test(s.charAt(j))) j++;
              attrValue = s.slice(vStart, j);
            }
          }
          if (attrName && !(attrName in attrs))
            attrs[attrName] = decodeEntities(attrValue);
        }
        var el = addElement(tag, attrs);
        i = j;
        if (VOID_TAGS[tag] || (selfClosing && SELF_CLOSING_TAGS[tag])) {
          // 不入栈
        } else if (RAW_TEXT_TAGS[tag] || RCDATA_TAGS[tag]) {
          if (!lower) lower = s.toLowerCase();
          var closeNeedle = "</" + tag;
          var closeAt = -1;
          var searchFrom = i;
          while (searchFrom < n) {
            var hit = lower.indexOf(closeNeedle, searchFrom);
            if (hit < 0) break;
            var after = s.charAt(hit + closeNeedle.length);
            if (after === "" || /[\s\/>]/.test(after)) { closeAt = hit; break; }
            searchFrom = hit + 1;
          }
          var rawContent = closeAt < 0 ? s.slice(i) : s.slice(i, closeAt);
          if (rawContent) {
            countNode();
            el.children.push({ type: "text", parent: el,
              data: RAW_TEXT_TAGS[tag] ? rawContent : decodeEntities(rawContent) });
          }
          if (closeAt < 0) { i = n; }
          else {
            var gt = s.indexOf(">", closeAt);
            i = gt < 0 ? n : gt + 1;
          }
        } else {
          stack.push(el);
        }
      } else if (c1 === "/" && /[a-zA-Z]/.test(s.charAt(lt + 2))) {
        /* 闭标签：弹栈到匹配处，游离闭合忽略 */
        var k = lt + 2;
        var cStart = k;
        while (k < n && /[a-zA-Z0-9:-]/.test(s.charAt(k))) k++;
        var closeTag = s.slice(cStart, k).toLowerCase();
        var gt2 = s.indexOf(">", k);
        i = gt2 < 0 ? n : gt2 + 1;
        for (var d = stack.length - 1; d >= 1; d--) {
          if (stack[d].tag === closeTag) { stack.length = d; break; }
        }
      } else if (c1 === "!") {
        if (s.slice(lt, lt + 4) === "<!--") {
          var endComment = s.indexOf("-->", lt + 4);
          i = endComment < 0 ? n : endComment + 3;
        } else if (s.slice(lt, lt + 9) === "<![CDATA[") {
          var endCdata = s.indexOf("]]>", lt + 9);
          addText(endCdata < 0 ? s.slice(lt + 9) : s.slice(lt + 9, endCdata), false);
          i = endCdata < 0 ? n : endCdata + 3;
        } else {
          var gt3 = s.indexOf(">", lt); // DOCTYPE 等声明
          i = gt3 < 0 ? n : gt3 + 1;
        }
      } else if (c1 === "?") {
        var gt4 = s.indexOf(">", lt);
        i = gt4 < 0 ? n : gt4 + 1;
      } else {
        addText("<"); // 游离的 < 是文本
        i = lt + 1;
      }
    }
    return root;
  }

  /* ---------- 序列化 / 文本（迭代） ---------- */
  function serializeNodes(nodes) {
    var out = [];
    var work = [];
    for (var a = nodes.length - 1; a >= 0; a--) work.push({ node: nodes[a] });
    while (work.length) {
      var item = work.pop();
      if (item.closeTag) { out.push("</" + item.closeTag + ">"); continue; }
      var node = item.node;
      if (node.type === "text") {
        var pTag = node.parent && node.parent.tag;
        out.push(RAW_TEXT_TAGS[pTag] ? node.data : escapeText(node.data));
        continue;
      }
      if (node.type === "root") {
        for (var b = node.children.length - 1; b >= 0; b--)
          work.push({ node: node.children[b] });
        continue;
      }
      var open = "<" + node.tag;
      Object.keys(node.attrs).forEach(function (k) {
        open += " " + k + '="' + escapeAttr(String(node.attrs[k])) + '"';
      });
      out.push(open + ">");
      if (VOID_TAGS[node.tag]) continue;
      work.push({ closeTag: node.tag });
      for (var c = node.children.length - 1; c >= 0; c--)
        work.push({ node: node.children[c] });
    }
    return out.join("");
  }
  function textOf(el) {
    if (el._mfBridged) return el._mfText || "";
    var out = [];
    var work = [el];
    while (work.length) {
      var node = work.pop();
      if (node.type === "text") { out.push(node.data); continue; }
      var kids = node.children || [];
      for (var i = kids.length - 1; i >= 0; i--) work.push(kids[i]);
    }
    return out.join("");
  }
  function descendantElements(el) {
    var out = [];
    var work = [];
    var kids = el.children || [];
    for (var i = kids.length - 1; i >= 0; i--) work.push(kids[i]);
    while (work.length) {
      var node = work.pop();
      if (node.type !== "tag") continue;
      out.push(node);
      var ck = node.children;
      for (var j = ck.length - 1; j >= 0; j--) work.push(ck[j]);
    }
    return out;
  }
  function childElements(el) {
    return (el.children || []).filter(function (c) { return c.type === "tag"; });
  }

  /* ---------- 选择器解析 ---------- */
  function splitGroups(selector) {
    var groups = [];
    var depthBracket = 0, depthParen = 0, quote = null, start = 0;
    for (var i = 0; i < selector.length; i++) {
      var ch = selector.charAt(i);
      if (quote) { if (ch === quote) quote = null; continue; }
      if (ch === '"' || ch === "'") quote = ch;
      else if (ch === "[") depthBracket++;
      else if (ch === "]") depthBracket--;
      else if (ch === "(") depthParen++;
      else if (ch === ")") depthParen--;
      else if (ch === "," && depthBracket === 0 && depthParen === 0) {
        groups.push(selector.slice(start, i));
        start = i + 1;
      }
    }
    groups.push(selector.slice(start));
    return groups;
  }

  function parseCompound(str) {
    var compound = { tag: null, id: null, classes: [], attrs: [], positional: null };
    var i = 0;
    var n = str.length;
    function readIdent(what) {
      var start = i;
      while (i < n && /[-_a-zA-Z0-9]/.test(str.charAt(i))) i++;
      if (i === start) throw unsupported("bad " + what + " in selector '" + str + "'");
      return str.slice(start, i);
    }
    if (str.charAt(0) === "*") { i = 1; }
    else if (/[a-zA-Z]/.test(str.charAt(0))) {
      var tStart = i;
      // 注意不含 ':'，否则 li:first 会把伪类吞进标签名（命名空间选择器不支持）
      while (i < n && /[a-zA-Z0-9-]/.test(str.charAt(i))) i++;
      compound.tag = str.slice(tStart, i).toLowerCase();
    }
    while (i < n) {
      var ch = str.charAt(i);
      if (ch === ".") { i++; compound.classes.push(readIdent("class")); }
      else if (ch === "#") { i++; compound.id = readIdent("id"); }
      else if (ch === "[") {
        i++;
        while (i < n && /\s/.test(str.charAt(i))) i++;
        var aStart = i;
        while (i < n && /[-_a-zA-Z0-9:]/.test(str.charAt(i))) i++;
        if (i === aStart) throw unsupported("bad attribute in selector '" + str + "'");
        var attrName = str.slice(aStart, i).toLowerCase();
        while (i < n && /\s/.test(str.charAt(i))) i++;
        var attrValue = null;
        if (str.charAt(i) === "=") {
          i++;
          while (i < n && /\s/.test(str.charAt(i))) i++;
          var q = str.charAt(i);
          if (q === '"' || q === "'") {
            var endQ = str.indexOf(q, i + 1);
            if (endQ < 0) throw unsupported("unterminated quote in selector '" + str + "'");
            attrValue = str.slice(i + 1, endQ);
            i = endQ + 1;
          } else {
            var vStart = i;
            while (i < n && !/[\s\]]/.test(str.charAt(i))) i++;
            if (i === vStart) throw unsupported("bad attribute value in selector '" + str + "'");
            attrValue = str.slice(vStart, i);
          }
          while (i < n && /\s/.test(str.charAt(i))) i++;
        } else if ("~^$*|!".indexOf(str.charAt(i)) >= 0) {
          throw unsupported("attribute operator '" + str.charAt(i) +
            "=' is not supported (selector '" + str + "')");
        }
        if (str.charAt(i) !== "]")
          throw unsupported("expected ']' in selector '" + str + "'");
        i++;
        compound.attrs.push({ name: attrName, value: attrValue });
      } else if (ch === ":") {
        i++;
        var pseudo = readIdent("pseudo-class").toLowerCase();
        if (compound.positional)
          throw unsupported("multiple positional pseudo-classes in '" + str + "'");
        if (pseudo === "first" || pseudo === "last") {
          compound.positional = { kind: pseudo, n: 0 };
        } else if (pseudo === "eq") {
          if (str.charAt(i) !== "(")
            throw unsupported(":eq requires (n) in selector '" + str + "'");
          var endP = str.indexOf(")", i);
          if (endP < 0) throw unsupported("unterminated :eq( in selector '" + str + "'");
          var numStr = str.slice(i + 1, endP).trim();
          if (!/^-?\d+$/.test(numStr))
            throw unsupported(":eq argument must be an integer in selector '" + str + "'");
          compound.positional = { kind: "eq", n: parseInt(numStr, 10) };
          i = endP + 1;
        } else {
          throw unsupported("pseudo-class :" + pseudo + " is not supported");
        }
      } else {
        throw unsupported("unexpected '" + ch + "' in selector '" + str + "'");
      }
    }
    if (!compound.tag && str.charAt(0) !== "*" && !compound.id &&
        compound.classes.length === 0 && compound.attrs.length === 0 &&
        !compound.positional)
      throw unsupported("empty compound selector '" + str + "'");
    return compound;
  }

  function parseGroup(groupStr) {
    var steps = [];
    var i = 0;
    var n = groupStr.length;
    var pendingCombinator = null; // 下一步的组合器
    while (i < n) {
      var hadSpace = false;
      while (i < n && /\s/.test(groupStr.charAt(i))) { i++; hadSpace = true; }
      if (i >= n) break;
      var ch = groupStr.charAt(i);
      if (ch === ">") {
        if (steps.length === 0)
          throw unsupported("selector must not start with '>'");
        if (pendingCombinator)
          throw unsupported("dangling combinator in selector '" + groupStr.trim() + "'");
        pendingCombinator = ">";
        i++;
        continue;
      }
      if (ch === "+" || ch === "~")
        throw unsupported("combinator '" + ch + "' is not supported");
      // 读一个 compound（括号/方括号/引号内的空白与 > 不算分隔）
      var start = i;
      var depthBracket = 0, depthParen = 0, quote = null;
      while (i < n) {
        var c = groupStr.charAt(i);
        if (quote) { if (c === quote) quote = null; i++; continue; }
        if (c === '"' || c === "'") quote = c;
        else if (c === "[") depthBracket++;
        else if (c === "]") depthBracket--;
        else if (c === "(") depthParen++;
        else if (c === ")") depthParen--;
        else if (depthBracket === 0 && depthParen === 0 &&
                 (/\s/.test(c) || c === ">" || c === "+" || c === "~")) break;
        i++;
      }
      var combinator = steps.length === 0 ? null
        : (pendingCombinator || (hadSpace ? " " : null));
      if (steps.length > 0 && !combinator)
        throw unsupported("missing combinator in selector '" + groupStr.trim() + "'");
      steps.push({ combinator: combinator,
        compound: parseCompound(groupStr.slice(start, i)) });
      pendingCombinator = null;
    }
    if (steps.length === 0) throw unsupported("empty selector");
    if (pendingCombinator)
      throw unsupported("selector must not end with a combinator");
    return steps;
  }

  function parseSelector(selector) {
    if (typeof selector !== "string" || !selector.trim())
      throw unsupported("selector must be a non-empty string");
    return splitGroups(selector).map(parseGroup);
  }

  /* ---------- 选择器求值 ---------- */
  function matchesCompound(el, compound) {
    if (!el || el.type !== "tag") return false;
    if (compound.tag && el.tag !== compound.tag) return false;
    if (compound.id !== null && el.attrs.id !== compound.id) return false;
    if (compound.classes.length) {
      var have = String(el.attrs["class"] || "").split(/\s+/);
      for (var i = 0; i < compound.classes.length; i++)
        if (have.indexOf(compound.classes[i]) < 0) return false;
    }
    for (var j = 0; j < compound.attrs.length; j++) {
      var a = compound.attrs[j];
      if (!(a.name in el.attrs)) return false;
      if (a.value !== null && el.attrs[a.name] !== a.value) return false;
    }
    return true;
  }
  function applyPositional(els, positional) {
    if (!positional || els.length === 0) return positional ? [] : els;
    if (positional.kind === "first") return [els[0]];
    if (positional.kind === "last") return [els[els.length - 1]];
    var idx = positional.n < 0 ? els.length + positional.n : positional.n;
    return idx >= 0 && idx < els.length ? [els[idx]] : [];
  }
  function dedupeSort(els) {
    var seen = new Set();
    var out = [];
    els.forEach(function (el) {
      if (!seen.has(el)) { seen.add(el); out.push(el); }
    });
    out.sort(function (a, b) { return (a._order || 0) - (b._order || 0); });
    return out;
  }
  function evalGroups(contextEls, groups) {
    var merged = [];
    groups.forEach(function (steps) {
      var current = contextEls;
      steps.forEach(function (step) {
        var candidates = [];
        current.forEach(function (ctx) {
          var pool = step.combinator === ">"
            ? childElements(ctx) : descendantElements(ctx);
          pool.forEach(function (el) {
            if (matchesCompound(el, step.compound)) candidates.push(el);
          });
        });
        current = applyPositional(dedupeSort(candidates), step.compound.positional);
      });
      merged = merged.concat(current);
    });
    return dedupeSort(merged);
  }
  // filter/is/not 只收 compound（可分组），带组合器的复杂选择器明确抛错
  function matchFilter(el, groups, indexInSet, setLength) {
    return groups.some(function (steps) {
      if (steps.length !== 1)
        throw unsupported("filter/is/not only support compound selectors");
      var compound = steps[0].compound;
      if (!matchesCompound(el, compound)) return false;
      if (!compound.positional) return true;
      var p = compound.positional;
      if (p.kind === "first") return indexInSet === 0;
      if (p.kind === "last") return indexInSet === setLength - 1;
      var idx = p.n < 0 ? setLength + p.n : p.n;
      return indexInSet === idx;
    });
  }

  /* ---------- 宿主桥接转调 ---------- */
  function bridgeSelect(html, selector) {
    var host = global.__musicFusionHost;
    if (!host || typeof host.htmlSelect !== "function") return null;
    var raw;
    try {
      raw = host.htmlSelect(html, selector);
    } catch (e) {
      throw unsupported("host htmlSelect failed: " + (e && e.message ? e.message : e));
    }
    var parsed = raw;
    if (typeof raw === "string") {
      try { parsed = JSON.parse(raw); }
      catch (e2) { throw unsupported("host htmlSelect returned invalid JSON"); }
    }
    if (parsed && !Array.isArray(parsed) && parsed.error)
      throw unsupported("host htmlSelect: " + parsed.error);
    if (!Array.isArray(parsed))
      throw unsupported("host htmlSelect must return a JSON array string");
    if (parsed.length > MAX_NODES)
      throw tooLarge("host htmlSelect result exceeds limit " + MAX_NODES);
    return parsed.map(function (item, idx) {
      var attrs = {};
      var srcAttrs = (item && item.attrs) || {};
      Object.keys(srcAttrs).forEach(function (k) {
        attrs[String(k).toLowerCase()] = String(srcAttrs[k]);
      });
      var tag = String((item && item.tag) || "").toLowerCase();
      return { type: "tag", tag: tag, name: tag, tagName: tag,
        attrs: attrs, attribs: attrs, children: [], parent: null,
        _order: idx, _mfBridged: true,
        _mfText: item && item.text != null ? String(item.text) : "",
        _mfHtml: item && item.html != null ? String(item.html) : "" };
    });
  }

  /* ---------- 集合 ---------- */
  function Collection(els, ctx) {
    this._ctx = ctx;
    this.length = els.length;
    for (var i = 0; i < els.length; i++) this[i] = els[i];
  }
  function wrap(els, ctx) { return new Collection(els, ctx); }
  function elsOf(coll) {
    var out = [];
    for (var i = 0; i < coll.length; i++) out.push(coll[i]);
    return out;
  }
  function assertNotBridged(coll, method) {
    if (coll._ctx && coll._ctx.bridged)
      throw unsupported("." + method + "() is not available on host-bridged " +
        "results (no DOM tree); re-select from the root instead");
  }

  Collection.prototype.toArray = function () { return elsOf(this); };
  Collection.prototype.get = function (index) {
    if (index === undefined) return elsOf(this);
    var idx = index < 0 ? this.length + index : index;
    return this[idx];
  };
  Collection.prototype.each = function (fn) {
    for (var i = 0; i < this.length; i++)
      if (fn.call(this[i], i, this[i]) === false) break;
    return this;
  };
  Collection.prototype.map = function (fn) {
    var values = [];
    for (var i = 0; i < this.length; i++) {
      var v = fn.call(this[i], i, this[i]);
      if (v === null || v === undefined) continue;
      if (Array.isArray(v)) values = values.concat(v);
      else values.push(v);
    }
    return {
      length: values.length,
      get: function (index) {
        return index === undefined ? values.slice()
          : values[index < 0 ? values.length + index : index];
      },
      toArray: function () { return values.slice(); },
    };
  };
  Collection.prototype.text = function (value) {
    if (value !== undefined)
      throw unsupported(".text(value) write is not supported (read-only subset)");
    return elsOf(this).map(textOf).join("");
  };
  Collection.prototype.html = function (value) {
    if (value !== undefined)
      throw unsupported(".html(value) write is not supported (read-only subset)");
    if (this.length === 0) return null;
    var el = this[0];
    if (el._mfBridged) return el._mfHtml;
    return serializeNodes(el.children || []);
  };
  Collection.prototype.attr = function (name, value) {
    if (value !== undefined)
      throw unsupported(".attr(name, value) write is not supported (read-only subset)");
    if (this.length === 0) return undefined;
    if (name === undefined) {
      var copy = {};
      var src = this[0].attrs;
      Object.keys(src).forEach(function (k) { copy[k] = src[k]; });
      return copy;
    }
    return this[0].attrs[String(name).toLowerCase()];
  };
  Collection.prototype.hasClass = function (cls) {
    return elsOf(this).some(function (el) {
      return String(el.attrs["class"] || "").split(/\s+/).indexOf(cls) >= 0;
    });
  };
  Collection.prototype.find = function (selector) {
    assertNotBridged(this, "find");
    if (typeof selector !== "string")
      throw unsupported(".find() only supports a selector string in this subset");
    return wrap(evalGroups(elsOf(this), parseSelector(selector)), this._ctx);
  };
  Collection.prototype.children = function (selector) {
    assertNotBridged(this, "children");
    var out = [];
    elsOf(this).forEach(function (el) { out = out.concat(childElements(el)); });
    var coll = wrap(dedupeSort(out), this._ctx);
    return selector === undefined ? coll : coll.filter(selector);
  };
  Collection.prototype.parent = function (selector) {
    assertNotBridged(this, "parent");
    var out = [];
    elsOf(this).forEach(function (el) {
      if (el.parent && el.parent.type === "tag") out.push(el.parent);
    });
    var coll = wrap(dedupeSort(out), this._ctx);
    return selector === undefined ? coll : coll.filter(selector);
  };
  function sibling(coll, direction, selector, method) {
    assertNotBridged(coll, method);
    var out = [];
    elsOf(coll).forEach(function (el) {
      if (!el.parent) return;
      var sibs = childElements(el.parent);
      var idx = sibs.indexOf(el);
      var next = sibs[idx + direction];
      if (next) out.push(next);
    });
    var result = wrap(dedupeSort(out), coll._ctx);
    return selector === undefined ? result : result.filter(selector);
  }
  Collection.prototype.next = function (selector) {
    return sibling(this, 1, selector, "next");
  };
  Collection.prototype.prev = function (selector) {
    return sibling(this, -1, selector, "prev");
  };
  Collection.prototype.filter = function (selectorOrFn) {
    var els = elsOf(this);
    var self = this;
    var kept;
    if (typeof selectorOrFn === "function") {
      kept = els.filter(function (el, i) {
        return !!selectorOrFn.call(el, i, el);
      });
    } else if (typeof selectorOrFn === "string") {
      var groups = parseSelector(selectorOrFn);
      kept = els.filter(function (el, i) {
        return matchFilter(el, groups, i, els.length);
      });
    } else {
      throw unsupported(".filter() requires a selector string or function");
    }
    return wrap(kept, self._ctx);
  };
  Collection.prototype.not = function (selectorOrFn) {
    var els = elsOf(this);
    var kept;
    if (typeof selectorOrFn === "function") {
      kept = els.filter(function (el, i) {
        return !selectorOrFn.call(el, i, el);
      });
    } else if (typeof selectorOrFn === "string") {
      var groups = parseSelector(selectorOrFn);
      kept = els.filter(function (el, i) {
        return !matchFilter(el, groups, i, els.length);
      });
    } else {
      throw unsupported(".not() requires a selector string or function");
    }
    return wrap(kept, this._ctx);
  };
  Collection.prototype.is = function (selector) {
    if (typeof selector !== "string")
      throw unsupported(".is() only supports a selector string in this subset");
    var groups = parseSelector(selector);
    var els = elsOf(this);
    return els.some(function (el, i) {
      return matchFilter(el, groups, i, els.length);
    });
  };
  Collection.prototype.eq = function (index) {
    var idx = index < 0 ? this.length + index : index;
    return wrap(idx >= 0 && idx < this.length ? [this[idx]] : [], this._ctx);
  };
  Collection.prototype.first = function () { return this.eq(0); };
  Collection.prototype.last = function () { return this.eq(-1); };
  Collection.prototype.slice = function (start, end) {
    return wrap(elsOf(this).slice(start, end), this._ctx);
  };
  // 写方法与未覆盖遍历：明确抛错而非 undefined 静默失败
  ["append", "prepend", "before", "after", "remove", "detach", "empty",
   "addClass", "removeClass", "toggleClass", "css", "val", "prop", "data",
   "removeAttr", "clone", "wrap", "unwrap", "replaceWith", "parents",
   "siblings", "closest", "contents", "add", "end"].forEach(function (method) {
    Collection.prototype[method] = function () {
      throw unsupported("." + method + "() is not supported (read-only subset)");
    };
  });

  /* ---------- load ---------- */
  function isElementLike(value) {
    return !!value && typeof value === "object" &&
      (value.type === "tag" || value.type === "root" ||
       (typeof value.tag === "string" && value.attrs &&
        typeof value.attrs === "object"));
  }

  function load(html) {
    if (html === null || html === undefined)
      throw unsupported("cheerio.load(html) requires an html string");
    if (typeof html !== "string") {
      if (typeof html === "number" || typeof html === "boolean") html = String(html);
      else throw unsupported("cheerio.load(html) requires an html string");
    }
    var root = parseHtml(html);
    var ctx = { root: root, html: html, bridged: false };

    function $(arg, context) {
      if (arg === null || arg === undefined) return wrap([], ctx);
      if (arg instanceof Collection) return arg;
      if (isElementLike(arg)) return wrap([arg], ctx);
      if (Array.isArray(arg))
        return wrap(arg.filter(isElementLike), ctx);
      if (typeof arg === "function")
        throw unsupported("$(fn) ready callback is not supported");
      if (typeof arg !== "string")
        throw unsupported("$() requires a selector string or element");
      var selector = arg.trim();
      if (selector.charAt(0) === "<")
        throw unsupported("$(html) DOM creation is not supported (read-only subset)");
      if (context !== undefined) {
        var contextColl = context instanceof Collection ? context
          : isElementLike(context) ? wrap([context], ctx) : null;
        if (!contextColl)
          throw unsupported("$(selector, context) context must be an element or collection");
        return contextColl.find(selector);
      }
      try {
        return wrap(evalGroups([root], parseSelector(selector)), ctx);
      } catch (e) {
        if (!e || e.code !== "MF_CHEERIO_UNSUPPORTED") throw e;
        var bridged = bridgeSelect(html, selector);
        if (bridged === null) throw e; // 无桥接：原样抛不支持
        return wrap(bridged, { root: root, html: html, bridged: true });
      }
    }
    $.html = function (arg) {
      if (arg === undefined) return serializeNodes(root.children);
      if (typeof arg === "string")
        return elsOf($(arg)).map(function (el) {
          return el._mfBridged
            ? "<" + el.tag + ">" + el._mfHtml + "</" + el.tag + ">"
            : serializeNodes([el]);
        }).join("");
      if (arg instanceof Collection)
        return elsOf(arg).map(function (el) { return serializeNodes([el]); }).join("");
      if (isElementLike(arg)) return serializeNodes([arg]);
      throw unsupported("$.html() requires no argument, a selector, or an element");
    };
    $.root = function () { return wrap([root], ctx); };
    $.load = load;
    return $;
  }

  global.__mfShims = global.__mfShims || {};
  global.__mfShims.cheerio = { load: load };
})(typeof globalThis !== "undefined" ? globalThis : this);
