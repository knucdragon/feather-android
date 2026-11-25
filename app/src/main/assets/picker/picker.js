// 깃털 요소 숨기기 — 누른 부분을 표시하고, 넓히거나 숨김 (페이지 위에 그림자 DOM으로 띄움)
(function () {
  if (window.__fbPicker) return;
  window.__fbPicker = 1;
  window.__fbPick = '';
  var host = document.createElement('div');
  host.style.cssText = 'position:fixed;inset:0;z-index:2147483647;pointer-events:none';
  var root = host.attachShadow({ mode: 'closed' });
  root.innerHTML = '<style>' +
    '.box{position:fixed;border:2px solid #3182F6;background:rgba(49,130,246,.18);border-radius:4px;pointer-events:none;transition:all .08s}' +
    '.bar{position:fixed;left:8px;right:8px;bottom:12px;display:flex;gap:8px;align-items:center;padding:10px 12px;border-radius:16px;' +
    'background:#191F28;color:#fff;font:15px/1.3 system-ui,sans-serif;pointer-events:auto;box-shadow:0 6px 24px rgba(0,0,0,.3)}' +
    '.bar span{flex:1}.bar button{border:0;border-radius:10px;padding:9px 12px;font:600 14px system-ui,sans-serif;background:#333D4B;color:#fff}' +
    '.bar .go{background:#3182F6}</style>' +
    '<div class="box" hidden></div><div class="bar"><span>✂️ 숨길 부분을 누르세요</span>' +
    '<button class="up">더 넓게</button><button class="go">숨기기</button><button class="no">취소</button></div>';
  var box = root.querySelector('.box'), msg = root.querySelector('span');
  var cur = null;
  function show(el) {
    cur = el;
    var r = el.getBoundingClientRect();
    box.hidden = false;
    box.style.left = r.left + 'px'; box.style.top = r.top + 'px';
    box.style.width = r.width + 'px'; box.style.height = r.height + 'px';
    msg.textContent = el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + ' · ' + Math.round(r.width) + '×' + Math.round(r.height);
  }
  function ok(s) { return /^[A-Za-z_][A-Za-z0-9_-]*$/.test(s); }
  function sel(el) {
    if (el.id && ok(el.id) && document.querySelectorAll('#' + el.id).length === 1) return '#' + el.id;
    var parts = [];
    for (var e = el, d = 0; e && e.nodeType === 1 && e !== document.body && d < 4; e = e.parentElement, d++) {
      var p = e.tagName.toLowerCase();
      if (e.id && ok(e.id)) { parts.unshift('#' + e.id + '>' ); break; }
      var cls = [].filter.call(e.classList, ok).slice(0, 2);
      if (cls.length) p += '.' + cls.join('.');
      var sib = e.parentElement ? [].filter.call(e.parentElement.children, function (x) { return x.tagName === e.tagName; }) : [];
      if (sib.length > 1 && !cls.length) p += ':nth-of-type(' + (sib.indexOf(e) + 1) + ')';
      parts.unshift(p);
      var s = parts.join('>').replace(/>>/g, '>');
      try { if (document.querySelectorAll(s).length === 1) return s; } catch (x) {}
    }
    return parts.join('>').replace(/>>/g, '>');
  }
  function end(v) {
    document.removeEventListener('click', click, true);
    host.remove();
    window.__fbPicker = 0;
    window.__fbPick = v;
  }
  function click(e) {
    if (e.composedPath && e.composedPath()[0] && root.contains(e.composedPath()[0])) return;
    e.preventDefault(); e.stopPropagation();
    var el = document.elementFromPoint(e.clientX, e.clientY);
    if (el && el !== host) show(el);
  }
  root.querySelector('.up').onclick = function () { if (cur && cur.parentElement && cur.parentElement !== document.body) show(cur.parentElement); };
  root.querySelector('.go').onclick = function () {
    if (!cur) return;
    var s = sel(cur);
    try { document.querySelectorAll(s).forEach(function (x) { x.style.setProperty('display', 'none', 'important'); }); } catch (x) {}
    end(s);
  };
  root.querySelector('.no').onclick = function () { end('-'); };
  document.addEventListener('click', click, true);
  (document.body || document.documentElement).appendChild(host);
})();
