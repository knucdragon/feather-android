(function (R) {
  // 깃털 확장 숨김 (uBO 절차형 숨김의 작은 부분집합)
  // :has-text · :matches-css(-before/-after) · :upward · :min-text-length · :matches-path · :remove() · { remove: true; }
  // 표준 CSS(:has :not :is)는 브라우저가 그대로 처리, 절차형이 든 :has/:not만 여기서
  // 규칙이 있는 사이트에서만 돌고, 바뀐 화면이 있을 때만 다시 봄 (0.1초씩 모아서)
  'use strict';
  if (window.__fbProc) return;
  try { Object.defineProperty(window, '__fbProc', { value: 1 }); } catch (e) { return; }
  var OPS = { 'has-text': 1, 'matches-css': 1, 'matches-css-before': 1, 'matches-css-after': 1, 'upward': 1, 'min-text-length': 1, 'matches-path': 1 };
  var PROC = /:(has-text|matches-css|matches-css-before|matches-css-after|upward|min-text-length|matches-path)\(/;
  var path = location.pathname + location.search;

  function skipQuote(s, i) { var q = s[i], j = i + 1; while (j < s.length && s[j] !== q) { if (s[j] === '\\') j++; j++; } return j + 1; }

  function parse(s) {
    var out = [], buf = '', i = 0, n = s.length;
    while (i < n) {
      var c = s[i];
      if (c === '\\') { buf += s.substr(i, 2); i += 2; continue; }
      if (c === '"' || c === "'") { var e = skipQuote(s, i); buf += s.slice(i, e); i = e; continue; }
      if (c === '[') {
        var j = i + 1;
        while (j < n && s[j] !== ']') { if (s[j] === '"' || s[j] === "'") { j = skipQuote(s, j); continue; } if (s[j] === '\\') j++; j++; }
        buf += s.slice(i, j + 1); i = j + 1; continue;
      }
      if (c === ':') {
        var m = /^:([a-z-]+)\(/.exec(s.slice(i, i + 40));
        if (m) {
          var st = i + m[0].length, dep = 1, k = st;
          while (k < n && dep > 0) {
            var d = s[k];
            if (d === '"' || d === "'") { k = skipQuote(s, k); continue; }
            if (d === '\\') { k += 2; continue; }
            if (d === '(') dep++; else if (d === ')') dep--;
            k++;
          }
          var arg = s.slice(st, k - 1), name = m[1];
          if (OPS[name] || ((name === 'has' || name === 'not') && PROC.test(arg))) {
            if (buf) out.push({ c: buf });
            buf = '';
            out.push({ o: name, a: arg });
            i = k;
            continue;
          }
          if ((name === 'is' || name === 'where') && PROC.test(arg)) return null;
          buf += s.slice(i, k); i = k; continue;
        }
      }
      buf += c; i++;
    }
    if (buf) out.push({ c: buf });
    return out;
  }

  function rx(a) {
    var m = /^\/(.+)\/([imsu]*)$/.exec(a);
    if (!m) return null;
    try { return new RegExp(m[1], m[2]); } catch (e) { return null; }
  }
  function esc(s) { return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); }
  function all(root, sel) { try { return Array.prototype.slice.call(root.querySelectorAll(sel)); } catch (e) { return null; } }
  function is(el, sel) { try { return el.matches(sel); } catch (e) { return false; } }

  // '+ div > span' → 형제에서 첫 마디를 찾고 나머지는 그 아래에서
  function sib(el, c) {
    var comb = c[0], s = c.slice(1).trim(), i = 0, dep = 0;
    for (; i < s.length; i++) {
      var ch = s[i];
      if (ch === '(' || ch === '[') dep++; else if (ch === ')' || ch === ']') dep--;
      else if (dep === 0 && (ch === ' ' || ch === '>' || ch === '+' || ch === '~')) break;
    }
    var head = s.slice(0, i), rest = s.slice(i), out = [];
    for (var x = el.nextElementSibling; x; x = x.nextElementSibling) {
      if (is(x, head)) out.push(x);
      if (comb === '+') break;
    }
    if (!rest.trim()) return out;
    var res = [];
    for (var k = 0; k < out.length; k++) {
      var r = /^\s*[+~]/.test(rest) ? sib(out[k], rest.trim()) : all(out[k], ':scope ' + rest);
      if (r === null) return null;
      for (var z = 0; z < r.length; z++) if (res.indexOf(r[z]) < 0) res.push(r[z]);
    }
    return res;
  }

  // 이어지는 CSS: 띄어쓰기·> 로 시작하면 아래, + ~ 이면 형제, 붙어 있으면 그 요소 자신을 거름
  function step(els, raw) {
    var t = raw.trim(), out = [];
    if (!t) return els;
    var lead = /^\s/.test(raw) || t[0] === '>';
    for (var k = 0; k < els.length; k++) {
      var r;
      if (t[0] === '+' || t[0] === '~') r = sib(els[k], t);
      else if (lead) r = all(els[k], ':scope ' + t);
      else r = is(els[k], '*' + t) ? [els[k]] : [];
      if (r === null) return null;
      for (var z = 0; z < r.length; z++) if (out.indexOf(r[z]) < 0) out.push(r[z]);
    }
    return out;
  }

  function op(s, els) {
    var a = s.a, n = s.o, out = [], i, el;
    if (n === 'has-text') {
      var r = rx(a);
      for (i = 0; i < els.length; i++) { var tx = els[i].textContent || ''; if (r ? r.test(tx) : tx.indexOf(a) >= 0) out.push(els[i]); }
      return out;
    }
    if (n === 'min-text-length') {
      var mn = parseInt(a, 10) || 0;
      for (i = 0; i < els.length; i++) if ((els[i].textContent || '').length >= mn) out.push(els[i]);
      return out;
    }
    if (n === 'matches-css' || n === 'matches-css-before' || n === 'matches-css-after') {
      var k = a.indexOf(':');
      if (k < 0) return null;
      var prop = a.slice(0, k).trim(), v = a.slice(k + 1).trim();
      var re = rx(v) || new RegExp('^' + esc(v) + '$');
      var ps = n === 'matches-css' ? null : (n === 'matches-css-before' ? '::before' : '::after');
      for (i = 0; i < els.length; i++) if (re.test(getComputedStyle(els[i], ps).getPropertyValue(prop))) out.push(els[i]);
      return out;
    }
    if (n === 'upward') {
      var num = /^\d+$/.test(a) ? parseInt(a, 10) : -1;
      for (i = 0; i < els.length; i++) {
        el = els[i];
        if (num >= 0) { for (var j = 0; j < num && el; j++) el = el.parentElement; }
        else { el = el.parentElement; try { el = el && el.closest(a); } catch (e) { return null; } }
        if (el && el !== document.documentElement && el !== document.body && out.indexOf(el) < 0) out.push(el);
      }
      return out;
    }
    if (n === 'matches-path') {
      var pr = rx(a);
      return (pr ? pr.test(path) : path.indexOf(a) >= 0) ? els : [];
    }
    if (n === 'has' || n === 'not') {
      var t = parse(a);
      if (!t) return null;
      for (i = 0; i < els.length; i++) {
        var hit = run(t, els[i], true);
        if (hit === null) return null;
        if ((hit.length > 0) === (n === 'has')) out.push(els[i]);
      }
      return out;
    }
    return null;
  }

  // 규칙 하나 실행 — rel이면 root 기준(:has/:not 안), 아니면 문서 전체
  function run(t, root, rel) {
    var els = null;
    for (var i = 0; i < t.length; i++) {
      var s = t[i];
      if (s.c !== undefined) {
        if (els === null) {
          var c = s.c.trim();
          if (!rel) els = all(document, c);
          else if (c[0] === '>') els = all(root, ':scope ' + c);
          else if (c[0] === '+' || c[0] === '~') els = sib(root, c);
          else if (c[0] === ':' && !/^\s/.test(s.c)) els = is(root, '*' + c) ? [root] : [];
          else els = all(root, ':scope ' + c);
        } else els = step(els, s.c);
      } else {
        if (els === null) { if (!rel) return null; els = [root]; }
        els = op(s, els);
      }
      if (els === null) return null;
      if (!els.length) return els;
    }
    return els || [];
  }

  var rules = [], css = '';
  for (var i = 0; i < R.length; i++) {
    var p = R[i].split('\t');
    if (p[0] === 's') { if (p.length > 2) css += p[1] + '{' + p[2] + '}\n'; continue; }
    var t = parse(p[1]);
    if (t && t.length) rules.push({ k: p[0], t: t });
  }
  if (css) {
    var st = document.createElement('style');
    st.textContent = css;
    (document.head || document.documentElement).appendChild(st);
  }
  if (!rules.length) return;

  function apply() {
    for (var i = 0; i < rules.length; i++) {
      var els;
      try { els = run(rules[i].t, document, false); } catch (e) { els = null; }
      if (!els) continue;
      for (var k = 0; k < els.length; k++) {
        var el = els[k];
        if (rules[i].k === 'r') { if (el.parentNode) el.parentNode.removeChild(el); }
        else if (el.style.getPropertyValue('display') !== 'none') el.style.setProperty('display', 'none', 'important');
      }
    }
  }

  // 바뀐 화면이 있을 때만 0.1초씩 모아서 (오래 걸리는 사이트면 간격을 늘림)
  var timer = 0, gap = 100;
  function later() {
    if (timer) return;
    timer = setTimeout(function () {
      timer = 0;
      var t0 = Date.now();
      apply();
      if (Date.now() - t0 > 30) gap = Math.min(gap * 2, 2000);
    }, gap);
  }
  apply();
  try { new MutationObserver(later).observe(document.documentElement, { childList: true, subtree: true }); } catch (e) {}
  document.addEventListener('DOMContentLoaded', later);
  window.addEventListener('load', later);
})
