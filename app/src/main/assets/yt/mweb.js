/*
 * 유튜브 모바일 웹(m.youtube.com) '가짜 로딩' 막기
 * - 광고를 빼고 재생해도 유튜브 서버가 광고 길이만큼(약 80%) 영상 데이터를 늦게 보냄 (SABR backoff)
 * - 재생 요청에 마지막 조작 시각(lactMilliseconds)을 넣으면 서버가 광고·대기를 붙이지 않음 (AdGuard 기본 필터 'Fix fake buffering on mobile website'와 같은 방식)
 * - 링크로 바로 연 첫 영상은 서버가 미리 만든 재생 정보를 써서 위 방법이 안 먹음
 *   → 재생하려는데 3초 넘게 한 칸도 못 나가면 그 영상만 한 번 다시 불러옴 (이때는 위 방법이 적용된 요청이 나감)
 */
(function () {
  'use strict';
  if (location.hostname !== 'm.youtube.com' || window.top !== window) return;
  var skip = /^\/(shorts|tv|embed)(\/|$)/;
  var asked = Object.create(null);

  function lact(pc, n) {
    if (!pc || typeof pc !== 'object' || pc.adPlaybackContext !== undefined) return false;
    var c = pc.contentPlaybackContext;
    if (!c || typeof c !== 'object') return false;
    c.lactMilliseconds = n;
    return true;
  }

  try {
    JSON.stringify = new Proxy(JSON.stringify, {
      apply: function (t, self, args) {
        try {
          var o = args[0];
          if (o && typeof o === 'object' && o.context && o.context.client && !skip.test(location.pathname)) {
            var n = String(Date.now());
            if (lact(o.playbackContext, n) && typeof o.videoId === 'string') asked[o.videoId] = 1;
            var r = o.playerRequest;
            if (r && typeof r === 'object' && lact(r.playbackContext, n) && typeof r.videoId === 'string') asked[r.videoId] = 1;
          }
        } catch (e) {}
        return Reflect.apply(t, self, args);
      }
    });
  } catch (e) {}

  // 링크로 바로 연 영상(첫 화면)만 지켜봄
  if (location.pathname !== '/watch') return;
  var m = /[?&]v=([\w-]{6,})/.exec(location.search);
  if (!m) return;
  var first = m[1], since = 0, last = -1, base = -1, tm = 0, born = Date.now();
  function stop() { if (tm) { clearInterval(tm); tm = 0; } }
  function tick() {
    var cur = /[?&]v=([\w-]{6,})/.exec(location.search);
    if (asked[first] || location.pathname !== '/watch' || !cur || cur[1] !== first || Date.now() - born > 600000) return stop();
    var p = document.getElementById('movie_player'), v = p && p.querySelector('video');
    if (!v || typeof p.loadVideoById !== 'function') { since = 0; return; }
    var ct = v.currentTime || 0;
    if (base < 0) base = ct;
    if (Math.abs(ct - base) > 1) return stop(); // 잘 재생됨
    var st = -9;
    try { if (typeof p.getPlayerState === 'function') st = p.getPlayerState(); } catch (e) {}
    var stuck = (!v.paused || st === 3) && v.readyState < 3 && Math.abs(ct - last) < 0.05;
    last = ct;
    if (!stuck) { since = 0; return; }
    if (!since) { since = Date.now(); return; }
    if (Date.now() - since < 3000) return;
    stop();
    try { p.loadVideoById(first, Math.floor(ct)); } catch (e) {}
  }
  tm = setInterval(tick, 500);
})();
