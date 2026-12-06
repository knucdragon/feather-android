/*
 * 유튜브 모바일 웹(m.youtube.com) '가짜 로딩' 막기 + 진단 기록
 * - 광고 자리를 지우고 재생해도 서버는 광고가 붙은 재생으로 여겨 첫 영상 데이터를 광고 길이만큼 늦게 보냄
 * - 재생 요청의 params를 '광고 없는 재생'으로 바꿔 서버가 광고 자체를 붙이지 않게 함
 *   (2026.11 실제 모바일 유튜브에서 확인: oAEBogYBLg → 광고 0개·재생 가능·화질 그대로, 영상 8개 모두.
 *    마지막 조작 시각(lactMilliseconds)·미리 보기 표시(isInlinePlaybackNoAd)는 효과 없었음)
 *   JSON.stringify · fetch · Request · XHR 본문 어디로 나가든, 유튜브가 빈 iframe에서 꺼낸 깨끗한 함수를 써도 바꿈
 * - 그래도 서버가 시작에 '기다려라'를 보내면(첫 영상 데이터 응답을 읽어 확인) 그 영상만 다시 불러옴
 *   (링크로 바로 열어 서버가 미리 만든 재생 정보 → 1단계 요청으로, 이미 1단계였으면 → 대안 값 eAFgAQ, 최대 두 번)
 * - 진단: 영상 ID·제목은 남기지 않고 V1·V2 같은 별칭과 시각·상태만 기록 → 메뉴 '유튜브 진단 복사'
 */
(function () {
  'use strict';
  if (location.hostname !== 'm.youtube.com') return;
  var W = window, TOP = W.top === W, SYM = Symbol.for('fbyt');
  var S, D;
  if (TOP) {
    S = { t0: Date.now(), log: [], ids: Object.create(null), n: 0, fixed: Object.create(null), variant: Object.create(null),
          ads: Object.create(null), back: Object.create(null), cur: '', watch: 0, media: false, vpn: 0, vpLogged: 0, ev: 0, busy: 0 };
    try { Object.defineProperty(document, SYM, { value: S }); } catch (e) { return; }
    D = document;
  } else {
    try { D = W.top.document; S = D[SYM]; } catch (e) {}
    if (!S) return;
  }
  var nStringify = JSON.stringify, nParse = JSON.parse;
  var skip = /^\/(shorts|tv|embed)(\/|$)/, IT = /\/youtubei\/v1\/(player|get_watch)(\?|$)/;

  function tag(id) { return id ? (S.ids[id] || (S.ids[id] = 'V' + (++S.n))) : '-'; }
  function log() {
    var a = [Date.now() - S.t0];
    for (var i = 0; i < arguments.length; i++) a.push(arguments[i]);
    if (S.log.length > 600) S.log.splice(0, 150);
    S.log.push(a.join(' '));
  }
  S.dump = S.dump || function () {
    var m = /Chrome\/(\d+)/.exec(navigator.userAgent);
    return '깃털 유튜브 진단 mweb3 · Chrome ' + (m ? m[1] : '?') + ' · ' + new Date(S.t0).toISOString().slice(0, 16) + '\n' + S.log.join('\n');
  };

  // 바꾼 함수도 toString은 원래 것처럼
  var masks = new WeakMap();
  function mask(p, o) { masks.set(p, o); return p; }
  try {
    var fts = Function.prototype.toString;
    Function.prototype.toString = mask(new Proxy(fts, { apply: function (t, self, a) { return Reflect.apply(t, masks.has(self) ? masks.get(self) : self, a); } }), fts);
  } catch (e) {}

  // ── 1단계: 재생 요청 고치기 ──
  var NOAD = ['', 'oAEBogYBLg', 'eAFgAQ']; // 단계별 '광고 없는 재생' params (덧붙이면 재생이 안 됨 → 통째로 바꿈)
  function fixPr(r, how) {
    if (!r || typeof r !== 'object' || typeof r.videoId !== 'string') return;
    var pc = r.playbackContext;
    if (!pc || typeof pc !== 'object' || pc.adPlaybackContext !== undefined || !pc.contentPlaybackContext) return;
    var id = r.videoId, v = S.variant[id], was = r.params;
    if (v === undefined) v = 1;
    if (v === 0) { log('req', how, tag(id), 'v0'); return; } // 고친 요청이 재생 불가였던 영상 → 손대지 않음
    r.params = NOAD[v];
    S.fixed[id] = Math.max(S.fixed[id] || 0, v);
    S.media = false; S.watch = 4; // 새 재생이 시작됨 → 처음 영상 데이터 응답 몇 개를 봄
    log('req', how, tag(id), 'v' + v, was ? 'had-params' : '');
  }
  function fixReq(o, how) {
    if (!o || typeof o !== 'object' || !o.context || typeof o.context !== 'object' || !o.context.client || skip.test(location.pathname)) return false;
    fixPr(o, how); // /player — videoId·playbackContext가 맨 위
    if (o.playerRequest && typeof o.playerRequest === 'object') fixPr(o.playerRequest, how); // /get_watch (앱 안에서 누를 때)
    return true;
  }
  function fixBody(url, body, how) {
    if (typeof body !== 'string' || body.length > 300000 || !IT.test(url)) return body;
    try { var o = nParse(body); if (fixReq(o, how)) return nStringify(o); } catch (e) {}
    return body;
  }
  function urlOf(i) { try { return typeof i === 'string' ? i : (i && i.url) || String(i); } catch (e) { return ''; } }

  try {
    JSON.stringify = mask(new Proxy(nStringify, { apply: function (t, self, a) {
      try { var o = a[0]; if (o && typeof o === 'object' && o.context) fixReq(o, 's'); } catch (e) {}
      return Reflect.apply(t, self, a);
    } }), nStringify);
  } catch (e) {}

  var nFetch = W.fetch;
  if (typeof nFetch === 'function') try {
    W.fetch = mask(new Proxy(nFetch, { apply: function (t, self, a) {
      var u = '';
      try {
        u = urlOf(a[0]);
        if (a[1] && typeof a[1].body === 'string') { var nb = fixBody(u, a[1].body, 'f'); if (nb !== a[1].body) a = [a[0], Object.assign({}, a[1], { body: nb })]; }
      } catch (e) {}
      var p = Reflect.apply(t, self, a);
      try { if (u.indexOf('googlevideo.com/videoplayback') > 0) vp(p, u, 'f'); } catch (e) {}
      return p;
    } }), nFetch);
  } catch (e) {}

  var NReq = W.Request;
  if (typeof NReq === 'function') try {
    W.Request = mask(new Proxy(NReq, { construct: function (t, a, nt) {
      try { if (a[1] && typeof a[1].body === 'string') { var nb = fixBody(urlOf(a[0]), a[1].body, 'r'); if (nb !== a[1].body) a = [a[0], Object.assign({}, a[1], { body: nb })]; } } catch (e) {}
      return Reflect.construct(t, a, nt);
    } }), NReq);
  } catch (e) {}

  var XP = W.XMLHttpRequest && W.XMLHttpRequest.prototype, xu = new WeakMap();
  if (XP) try {
    var nOpen = XP.open, nSend = XP.send;
    XP.open = mask(new Proxy(nOpen, { apply: function (t, self, a) { try { xu.set(self, String(a[1] || '')); } catch (e) {} return Reflect.apply(t, self, a); } }), nOpen);
    XP.send = mask(new Proxy(nSend, { apply: function (t, self, a) {
      try {
        var u = xu.get(self) || '';
        if (typeof a[0] === 'string') { var nb = fixBody(u, a[0], 'x'); if (nb !== a[0]) a = [nb]; }
        if (u.indexOf('googlevideo.com/videoplayback') > 0) vpx(self, u);
      } catch (e) {}
      return Reflect.apply(t, self, a);
    } }), nSend);
  } catch (e) {}

  // 유튜브가 빈 iframe에서 깨끗한 함수를 꺼내 가도 고친 함수를 쓰게
  var patched = new WeakSet();
  function patchWin(w) {
    try {
      if (!w || w === W || patched.has(w)) return;
      patched.add(w);
      if (w.location.hostname && w.location.hostname !== location.hostname) return;
      w.JSON.stringify = JSON.stringify;
      w.JSON.parse = JSON.parse;
      w.fetch = W.fetch;
      w.Request = W.Request;
      var xp = w.XMLHttpRequest && w.XMLHttpRequest.prototype;
      if (xp) { xp.open = XP.open; xp.send = XP.send; }
    } catch (e) {}
  }
  ['contentWindow', 'contentDocument'].forEach(function (k) {
    try {
      var IP = W.HTMLIFrameElement.prototype, d = Object.getOwnPropertyDescriptor(IP, k);
      if (!d || !d.get) return;
      var g = d.get;
      Object.defineProperty(IP, k, { configurable: true, enumerable: d.enumerable, get: mask(new Proxy(g, { apply: function (t, self, a) {
        var r = Reflect.apply(t, self, a);
        try { patchWin(k === 'contentWindow' ? r : r && r.defaultView); } catch (e) {}
        return r;
      } }), g) });
    } catch (e) {}
  });

  // ── 재생 정보 살펴보기 (광고가 붙었는지·SABR인지·재생 가능한지) ──
  function seePr(pr, how) {
    if (!pr || typeof pr !== 'object' || !pr.videoDetails || !pr.playabilityStatus) return;
    var id = pr.videoDetails.videoId;
    if (typeof id !== 'string') return;
    var ads = !!((pr.adPlacements && pr.adPlacements.length) || (pr.adSlots && pr.adSlots.length) || (pr.playerAds && pr.playerAds.length));
    var sabr = !!(pr.streamingData && pr.streamingData.serverAbrStreamingUrl);
    var st = String(pr.playabilityStatus.status);
    log('pr', how, tag(id), 'ads=' + (ads ? 1 : 0), 'sabr=' + (sabr ? 1 : 0), st, pr.videoDetails.isLive ? 'live' : '');
    if (ads) S.ads[id] = 1;
    S.cur = id; S.media = false; S.watch = 4; S.vpn = 0; S.vpLogged = 0; S.ev = 0;
    // 바꾼 요청으로 받은 재생 정보가 재생 불가면 → 한 단계 되돌려(대안 값 → 기본 값 → 손대지 않음) 한 번만 다시
    var cv = S.variant[id] === undefined ? 1 : S.variant[id];
    if (st !== 'OK' && S.fixed[id] && cv >= 1 && !S.back[id]) {
      S.back[id] = 1; S.variant[id] = cv - 1;
      log('fallback', tag(id), 'v' + (cv - 1));
      setTimeout(function () { load(id, 'fallback'); }, 0);
    }
  }
  // ── 쇼츠 사이 광고 빼기 (깃털 튜브) — 다음 쇼츠 목록(reel_watch_sequence)에서 광고 항목만 지움 ──
  function pruneReels(r) {
    if (!r || typeof r !== 'object' || !Array.isArray(r.entries)) return;
    var n = r.entries.length;
    r.entries = r.entries.filter(function (e) {
      try { var p = e && e.command && e.command.reelWatchEndpoint && e.command.reelWatchEndpoint.adClientParams; return !(p && p.isAd); } catch (x) { return true; }
    });
    if (r.entries.length !== n) log('reel-ads', n - r.entries.length);
  }
  function look(r, how) {
    if (!r || typeof r !== 'object') return;
    if (Array.isArray(r)) { for (var i = 0; i < r.length && i < 6; i++) if (r[i] && r[i].playerResponse) seePr(r[i].playerResponse, how); return; }
    if (r.playerResponse) seePr(r.playerResponse, how); else if (r.videoDetails) seePr(r, how);
  }
  try {
    JSON.parse = mask(new Proxy(nParse, { apply: function (t, self, a) {
      var r = Reflect.apply(t, self, a);
      try { if (r && typeof r === 'object' && typeof a[0] === 'string' && a[0].length > 3000) look(r, 'p'); } catch (e) {}
      try { if (r && typeof r === 'object' && r.entries) pruneReels(r); } catch (e) {}
      return r;
    } }), nParse);
  } catch (e) {}
  var RP = W.Response && W.Response.prototype, nJson = RP && RP.json;
  if (nJson) try {
    RP.json = mask(new Proxy(nJson, { apply: function (t, self, a) {
      var p = Reflect.apply(t, self, a);
      try { if (self && IT.test(self.url)) p.then(function (r) { try { look(r, 'j'); } catch (e) {} }, function () {}); } catch (e) {}
      // 쇼츠 목록은 받은 그 자리에서 광고 항목을 빼서 넘김
      try { if (self && /\/youtubei\/v1\/reel\//.test(self.url)) return p.then(function (r) { try { pruneReels(r); } catch (e) {} return r; }); } catch (e) {}
      return p;
    } }), nJson);
  } catch (e) {}
  // 링크로 바로 연 영상: 서버가 페이지에 넣어 보낸 재생 정보 (방패 스크립트릿이 광고 자리를 지우기 전에 봄)
  if (TOP) try {
    var ipr;
    Object.defineProperty(W, 'ytInitialPlayerResponse', { configurable: true,
      get: function () { return ipr; },
      set: function (v) { ipr = v; try { if (v && typeof v === 'object') look(v, 'init'); } catch (e) {} } });
  } catch (e) {}

  // ── 영상 데이터 응답 읽기: 서버가 '기다려라'를 보냈는지 ──
  function rv(b, i) { // UMP 가변 길이 정수
    if (i >= b.length) return null;
    var x = b[i], n = x < 128 ? 1 : x < 192 ? 2 : x < 224 ? 3 : x < 240 ? 4 : 5;
    if (i + n > b.length) return null;
    var v = n === 1 ? x : n === 2 ? (x & 63) + 64 * b[i + 1] : n === 3 ? (x & 31) + 32 * (b[i + 1] + 256 * b[i + 2])
      : n === 4 ? (x & 15) + 16 * (b[i + 1] + 256 * (b[i + 2] + 256 * b[i + 3])) : b[i + 1] + 256 * (b[i + 2] + 256 * (b[i + 3] + 256 * b[i + 4]));
    return [v, n];
  }
  function lv(b, i) { // protobuf varint
    var v = 0, m = 1, x;
    do { if (i >= b.length) return null; x = b[i++]; v += (x & 127) * m; m *= 128; } while ((x & 128) && m < 1e15);
    return [v, i];
  }
  function pb(b) {
    var o = {}, i = 0;
    while (i < b.length) {
      var k = lv(b, i); if (!k) break; i = k[1];
      var f = Math.floor(k[0] / 8), w = k[0] % 8;
      if (w === 0) { var v = lv(b, i); if (!v) break; i = v[1]; o[f] = v[0]; }
      else if (w === 2) { var l = lv(b, i); if (!l) break; i = l[1] + l[0]; o[f] = 'b' + l[0]; }
      else if (w === 1) i += 8; else if (w === 5) i += 4; else break;
    }
    return o;
  }
  function policy(pl, k) {
    var o = pb(pl);
    log('policy', k, nStringify(o));
    var ms = o[4]; // NextRequestPolicy.backoff_time_ms
    // 재생 중 버퍼가 넉넉할 때 오는 보통 대기는 그대로 — 아직 볼 데이터가 하나도 없을 때(시작)만
    if (typeof ms === 'number' && ms >= 1500 && !S.media && startup()) {
      var id = curId();
      log('backoff', ms, tag(id));
      reload(id, 'backoff');
    }
  }
  function parts(buf, k, st) {
    for (;;) {
      var a = rv(buf, st.pos); if (!a) return 0;
      var b = rv(buf, st.pos + a[1]); if (!b) return 0;
      var type = a[0], size = b[0], hs = a[1] + b[1];
      if (type === 20 || type === 21) { st.seen.push(type); S.media = true; return 1; } // 영상 데이터가 오기 시작함
      if (st.pos + hs + size > buf.length) return size > 65536 ? 1 : 0;
      st.seen.push(type);
      if (type === 35) policy(buf.subarray(st.pos + hs, st.pos + hs + size), k);
      st.pos += hs + size;
    }
  }
  function readUmp(rd, k) {
    var buf = new Uint8Array(0), st = { pos: 0, seen: [] }, total = 0, done = false;
    function end(cancel) { if (done) return; done = true; if (cancel) try { rd.cancel(); } catch (e) {} log('ump', k, st.seen.join(',') || '-'); }
    function step(res) {
      if (done) return;
      if (res.done) { parts(buf, k, st); return end(false); }
      var c = res.value; total += c.length;
      var nb = new Uint8Array(buf.length - st.pos + c.length); nb.set(buf.subarray(st.pos)); nb.set(c, buf.length - st.pos); buf = nb; st.pos = 0;
      if (parts(buf, k, st) || total > 262144) return end(true);
      rd.read().then(step, function () { end(false); });
    }
    rd.read().then(step, function () { end(false); });
  }
  function vpNote(u, how) {
    var k = ++S.vpn, sabr = /[?&]sabr=1/.test(u);
    if (S.vpLogged < 12) { S.vpLogged++; log('vp', how, k, sabr ? 'sabr' : 'plain', /[?&]ctier=/.test(u) ? 'ctier' : ''); }
    if (!sabr || S.watch <= 0 || S.media) return 0;
    S.watch--;
    return k;
  }
  function vp(p, u, how) {
    var k = vpNote(u, how);
    if (!k) return;
    p.then(function (r) { try { if (r && r.ok && r.body) readUmp(r.clone().body.getReader(), k); else log('vp-status', k, r && r.status); } catch (e) {} },
      function () { log('vp-fail', k); });
  }
  function vpx(x, u) {
    var k = vpNote(u, 'x');
    if (!k) return;
    x.addEventListener('load', function () {
      try {
        var r = x.response;
        if (r instanceof ArrayBuffer) { var st = { pos: 0, seen: [] }; parts(new Uint8Array(r), k, st); log('ump', k, st.seen.join(',') || '-'); }
        else log('vp-type', k, x.responseType || 'text');
      } catch (e) {}
    });
  }

  // ── 다시 불러오기 ──
  function player() { var p = D.getElementById('movie_player'); return p && typeof p.loadVideoById === 'function' ? p : null; }
  /** 지금 화면의 영상 (미리 받아 둔 다른 영상의 재생 정보와 헷갈리지 않게 주소·플레이어 기준) */
  function curId() {
    try {
      var l = D.location, m = /[?&]v=([\w-]{6,})/.exec(l.search);
      if (l.pathname === '/watch' && m) return m[1];
      var p = player(), d = p && typeof p.getVideoData === 'function' && p.getVideoData();
      if (d && typeof d.video_id === 'string') return d.video_id;
    } catch (e) {}
    return '';
  }
  /** 시작 단계인가 — 영상 요소가 아직 재생할 만큼의 데이터를 못 받음 */
  function startup() {
    var p = player(), v = p && p.querySelector('video');
    return !v || v.readyState < 3;
  }
  function load(id, why) {
    var p = player();
    if (!p) { log('reload-noapi', why); return false; }
    var v = p.querySelector('video'), at = v ? Math.floor(v.currentTime || 0) : 0;
    S.busy = Date.now(); S.media = false; S.watch = 4;
    log('reload', why, tag(id), 'v' + (S.variant[id] === undefined ? 1 : S.variant[id]), at);
    try { p.loadVideoById(id, at); return true; } catch (e) { log('reload-err', why); return false; }
  }
  function reload(id, why) {
    if (!id || Date.now() - S.busy < 2000) return;
    var next = (S.variant[id] !== undefined ? S.variant[id] : (S.fixed[id] || 0)) + 1;
    if (S.back[id] || next > 2) { log('give-up', why, tag(id)); return; }
    S.variant[id] = next;
    load(id, why);
  }

  if (!TOP) return;

  // 영상 요소 상태 (진단)
  ['loadstart', 'loadedmetadata', 'canplay', 'waiting', 'playing', 'pause', 'stalled', 'error', 'emptied'].forEach(function (n) {
    document.addEventListener(n, function (e) {
      var v = e.target;
      if (!v || v.tagName !== 'VIDEO' || S.ev > 60) return;
      S.ev++;
      log('ev', n, v.readyState, Math.round((v.currentTime || 0) * 10) / 10);
    }, true);
  });

  // 영상 데이터 응답을 못 읽는 경우의 대비: 광고가 붙었던 영상이 재생하려는데 3초 넘게 한 칸도 못 나가면
  var since = 0, last = -1, lastId = '';
  setInterval(function () {
    var id = location.pathname === '/watch' ? curId() : '';
    if (!id || !S.ads[id]) { since = 0; return; }
    if (id !== lastId) { lastId = id; since = 0; last = -1; }
    var p = player(), v = p && p.querySelector('video');
    if (!v) { since = 0; return; }
    var ct = v.currentTime || 0, st = -9;
    try { if (typeof p.getPlayerState === 'function') st = p.getPlayerState(); } catch (e) {}
    var stuck = (!v.paused || st === 3) && v.readyState < 3 && Math.abs(ct - last) < 0.05;
    last = ct;
    if (!stuck) { since = 0; return; }
    if (!since) { since = Date.now(); return; }
    if (Date.now() - since < 3000) return;
    since = 0;
    log('stall', tag(id), v.readyState, st);
    reload(id, 'stall');
  }, 500);
})();
