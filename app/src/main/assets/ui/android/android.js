// 깃털 안드로이드 — 페이지별 손질(새 탭 통계·미리 연결)과 안드로이드 전용 화면(설정·읽기 모드·읽기 목록)
'use strict';
(() => {
  const wv = window.chrome && window.chrome.webview;
  const send = (m) => wv && wv.postMessage(m);
  const handlers = {};
  const on = (t, f) => { (handlers[t] = handlers[t] || []).push(f); };
  wv && wv.addEventListener('message', (e) => { const d = e.data; if (d && handlers[d.t]) handlers[d.t].forEach((f) => f(d)); });
  const $ = (id) => document.getElementById(id);
  const el = (tag, attrs, ...kids) => {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) { if (k === 'text') n.textContent = v; else n.setAttribute(k, v); }
    kids.forEach((k) => n.append(k));
    return n;
  };
  const page = document.body.dataset.page;
  const lead = document.querySelector('.lead');
  const toast = (text) => {
    const t = $('toast');
    if (!t) return;
    t.textContent = text;
    t.classList.add('show');
    clearTimeout(t._t);
    t._t = setTimeout(() => t.classList.remove('show'), 1800);
  };
  on('toast', (d) => toast(d.text));

  if (page === 'history' && lead) lead.textContent = '최근 90일 기록을 이 폰에만 보관함 (비밀 탭 기록은 남기지 않음)';
  if (page === 'bookmarks' && lead) lead.textContent = '메뉴 › ☆ 로 지금 페이지 추가 · 설정에서 다른 브라우저와 주고받기';

  // ── 새 탭: 아낀 시간·데이터, 바로 가기를 누르는 순간 미리 연결 ──
  if (page === 'newtab') {
    const chips = document.querySelector('.ntp-chips');
    const stats = el('div', { class: 'fb-stats', id: 'fbstats' });
    chips && chips.after(stats);
    const fmtTime = (ms) => { const m = Math.round(ms / 60000); return m >= 60 ? `${Math.floor(m / 60)}시간 ${m % 60}분` : m >= 1 ? `${m}분` : `${Math.round(ms / 1000)}초`; };
    const fmtBytes = (b) => b >= 1e9 ? `${(b / 1e9).toFixed(1)}GB` : b >= 1e6 ? `${Math.round(b / 1e6)}MB` : `${Math.round(b / 1e3)}KB`;
    on('ntp', (d) => {
      const s = d.stats;
      document.body.classList.toggle('fb-secret', !!d.secret);
      if (!s || !s.blocked) { stats.textContent = ''; return; }
      stats.textContent = '';
      let more = '';
      if (s.consent) more += ` · 쿠키 동의창 ${s.consent.toLocaleString('ko-KR')}번 거절`;
      if (s.lcp) more += ` · 평균 표시 ${(s.lcp / 1000).toFixed(1)}초`;
      stats.append(el('span', { class: 'emoji', text: '🛡️' }), ` 광고·추적 ${s.blocked.toLocaleString('ko-KR')}개 막음 · 시간 약 ${fmtTime(s.ms)} · 데이터 약 ${fmtBytes(s.bytes)} 아낌${more}`);
    });
    document.addEventListener('pointerdown', (e) => {
      const tile = e.target.closest && e.target.closest('.tile');
      if (!tile) return;
      const url = (tile.getAttribute('title') || '').split('\n')[1];
      if (url) send({ t: 'ntp.hover', url });
    }, { capture: true, passive: true });
  }

  // ── 읽기 모드 ──
  if (page === 'reader') {
    const box = $('rd');
    let zoom = 18, url = '', speaking = false;
    const setZoom = (z) => { zoom = Math.max(14, Math.min(28, z)); box.style.fontSize = zoom + 'px'; send({ t: 'reader.zoom', value: zoom * 5 }); };
    // 받은 본문 정리: 스크립트·틀·양식·이벤트 속성 지우고, 링크·그림은 http(s)만
    const clean = (html) => {
      // 먼저 글자에서 이벤트 속성·javascript: 주소를 걷어 내고, 그다음 DOM에서 한 번 더
      html = html.replace(/\s(on[a-z]+)\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)/gi, '').replace(/(href|src)\s*=\s*(["']?)\s*javascript:/gi, '$1=$2#');
      const doc = new DOMParser().parseFromString(html, 'text/html');
      doc.querySelectorAll('script,style,iframe,object,embed,form,input,button,textarea,select,link,meta,base,noscript,svg,video,audio,source').forEach((n) => n.remove());
      doc.querySelectorAll('*').forEach((n) => {
        for (const a of [...n.attributes]) {
          const k = a.name.toLowerCase();
          if (k.startsWith('on') || k === 'style' || k === 'srcset' || k === 'class' || k === 'id') n.removeAttribute(a.name);
        }
        if (n.tagName === 'A') { if (!/^https?:/i.test(n.getAttribute('href') || '')) n.removeAttribute('href'); n.setAttribute('rel', 'noreferrer'); }
        if (n.tagName === 'IMG') { if (!/^https:/i.test(n.getAttribute('src') || '')) n.remove(); else { n.setAttribute('loading', 'lazy'); n.setAttribute('referrerpolicy', 'no-referrer'); } }
      });
      return doc.body;
    };
    on('reader', (d) => {
      if (d.empty) { box.textContent = '읽을 글이 없음 — 뒤로 가서 다시 시도해 주세요'; return; }
      url = d.url;
      document.title = d.title || '읽기 모드';
      box.textContent = '';
      box.append(el('p', { class: 'rd-site', text: `${d.site || ''} · 약 ${d.minutes}분` }), el('h1', { text: d.title || '' }));
      if (d.byline) box.append(el('p', { class: 'rd-by', text: d.byline }));
      const body = clean(d.html || '');
      while (body.firstChild) box.append(body.firstChild);
      if (d.speak) send({ t: 'reader.speak' });
    });
    on('reader.state', (d) => { speaking = d.speaking; $('rdsay').lastChild.textContent = speaking ? ' 멈춤' : ' 듣기'; });
    $('rdsay').addEventListener('click', () => send({ t: speaking ? 'reader.stop' : 'reader.speak' }));
    $('rdminus').addEventListener('click', () => setZoom(zoom - 2));
    $('rdplus').addEventListener('click', () => setZoom(zoom + 2));
    $('rdorig').addEventListener('click', () => { if (url) send({ t: 'open', url }); });
    send({ t: 'reader.get' });
    return;
  }

  // ── 읽기 목록 ──
  if (page === 'reading') {
    const list = $('rllist');
    on('rl.list', (d) => {
      list.textContent = '';
      if (!d.items.length) { list.append(el('p', { class: 'muted', text: '아직 없음 — 읽고 싶은 페이지에서 메뉴 › 읽기 목록에 추가 (📥 오프라인 저장이면 인터넷 없이도 열림)' })); return; }
      for (const it of d.items) {
        const main = el('div', { class: 'main' }, el('div', { class: 'title', text: it.title }), el('div', { class: 'url muted', text: it.url.replace(/^https?:\/\//, '') }));
        main.addEventListener('click', () => send({ t: 'open', url: it.url }));
        const del = el('button', { class: 'btn sm', text: '다 읽음' });
        del.addEventListener('click', () => send({ t: 'rl.remove', id: it.id }));
        const acts = el('div', { class: 'acts' });
        if (it.offline > 0) {
          const off = el('button', { class: 'btn sm', text: '📥 저장본', title: '인터넷 없이 열기 (' + (it.offline / 1048576).toFixed(1) + 'MB)' });
          off.addEventListener('click', () => send({ t: 'rl.offline', id: it.id }));
          acts.append(off);
        }
        acts.append(del);
        list.append(el('div', { class: 'item' }, main, acts));
      }
    });
    send({ t: 'rl.list' });
    return;
  }

  // ── 위험 사이트 경고 ──
  if (page === 'warn') {
    const u = new URLSearchParams(location.search).get('u') || '';
    let host = '';
    try { host = new URL(u).hostname; } catch (e) { /* 주소가 이상하면 열기 단추를 숨김 */ }
    $('whost').textContent = host || '알 수 없는 주소';
    $('wurl').textContent = u;
    $('wleave').addEventListener('click', () => send({ t: 'warn.leave' }));
    if (!host) $('wgo').classList.add('hidden');
    $('wgo').addEventListener('click', () => { if (confirm(`${host}\n\n피싱·악성 사이트 목록에 있는 곳임. 그래도 열까요?`)) send({ t: 'warn.go', url: u }); });
    return;
  }

  if (page !== 'asettings') return;

  // ── 안드로이드 설정 ─────────────────────────────
  let st = null;
  const LISTS = { js_off: '스크립트를 끈 사이트', desktop_sites: '항상 PC 버전', forget: '탭을 닫으면 쿠키를 지우는 사이트', http_ok: 'HTTPS가 안 돼 http로 여는 사이트', site_zoom: '사이트별 글자 크기', hidden: '요소를 숨긴 사이트', cookie_ok: '제3자 쿠키를 허용한 사이트' };
  function render() {
    if (!st) return;
    document.querySelectorAll('.seg[data-key]').forEach((seg) => {
      const v = String(st.s[seg.dataset.key]);
      seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === v));
    });
    $('ver').textContent = `깃털 ${st.version}`;
    $('engine').textContent = `웹 엔진 ${st.engine}` + (st.can && !st.can.secret ? ' — 비밀 탭을 쓰려면 Android System WebView 업데이트가 필요함' : '');
    if (document.activeElement !== $('customlists')) $('customlists').value = st.s.custom_lists || '';
    $('consent').textContent = st.consentTotal > 0 ? `지금까지 ${st.consentTotal.toLocaleString('ko-KR')}번 거절 — 동의창이 보이면 '거부'를 대신 눌러 줌` : "동의창이 보이면 '거부'를 대신 눌러 줌 (DuckDuckGo autoconsent)";
    $('blocked').textContent = st.blockedTotal > 0 ? `지금까지 ${st.blockedTotal.toLocaleString('ko-KR')}개 막음` : '아직 막은 것 없음';
    $('stamp').textContent = st.shieldStamp ? `목록: ${new Date(st.shieldStamp).toLocaleDateString('ko-KR')} ${st.shieldDevice ? '(이 폰에서 갱신)' : '(앱에 든 것)'}` : '';
    $('defstate').textContent = st.isDefault ? '깃털이 기본 브라우저임' : '다른 브라우저가 기본으로 설정돼 있음';
    const af = st.autofill || {};
    $('afstate').textContent = af.supported === false ? '이 휴대폰은 자동 입력을 지원하지 않음'
      : af.on ? `켜짐 · ${af.service || '자동 입력 서비스'}` : "꺼짐 — '휴대폰 설정'에서 Google이나 삼성 패스를 고름";
    $('afstate').classList.toggle('warn', af.supported !== false && !af.on);
    $('setdef').classList.toggle('hidden', !!st.isDefault);
    if (document.activeElement !== $('mailurl')) $('mailurl').value = st.s.mail_url;
    $('gmailrow').classList.toggle('hidden', !st.gmailInstalled);
    const off = st.shieldOff || [];
    $('offlist').textContent = off.length ? `차단을 끈 사이트: ${off.join(', ')}` : '';
    $('offrow').classList.toggle('hidden', !off.length);
    // 주소창 옆 버튼
    const sel = $('barbtn');
    if (!sel.options.length) for (const b of st.buttons) sel.append(el('option', { value: b.id, text: b.label }));
    sel.value = st.s.bar_button;
    // 내 검색 엔진
    const eng = $('englist');
    eng.textContent = '';
    for (const e of st.engines) {
      const rm = el('button', { class: 'btn sm', text: '빼기' });
      rm.addEventListener('click', () => send({ t: 'engine.remove', name: e.name }));
      eng.append(el('div', { class: 'row' }, el('div', { class: 'grow' }, `${e.name}${e.kw ? ` (${e.kw})` : ''}`, el('div', { class: 'muted mono', text: e.url })), rm));
    }
    // 사이트별 설정 목록
    const sl = $('sitelists');
    sl.textContent = '';
    let any = false;
    for (const [k, label] of Object.entries(LISTS)) {
      const items = (st.lists && st.lists[k]) || [];
      if (!items.length) continue;
      any = true;
      const clr = el('button', { class: 'btn sm', text: '모두 지우기' });
      clr.addEventListener('click', () => send({ t: 'site.clear', list: k }));
      sl.append(el('div', { class: 'row' }, el('div', { class: 'grow' }, label, el('div', { class: 'muted', text: items.join(', ') })), clr));
    }
    if (!any) sl.append(el('p', { class: 'muted', text: '따로 정한 사이트가 없음' }));
    // 종료할 때 지울 것
    const what = st.s.clear_what || [];
    document.querySelectorAll('#exitbox input').forEach((c) => { c.checked = what.includes(c.value); });
  }
  document.querySelectorAll('.seg[data-key]').forEach((seg) => seg.addEventListener('click', (e) => {
    const b = e.target.closest('button');
    if (!b) return;
    send({ t: 'settings.set', key: seg.dataset.key, value: b.dataset.v });
  }));
  $('barbtn').addEventListener('change', (e) => send({ t: 'settings.set', key: 'bar_button', value: e.target.value }));
  $('mailsave').addEventListener('click', () => send({ t: 'settings.set', key: 'mail_url', value: $('mailurl').value.trim() }));
  $('setdef').addEventListener('click', () => send({ t: 'browser.default' }));
  $('updcheck').addEventListener('click', () => { send({ t: 'update.check' }); toast('새 버전 확인 중…'); });
  $('shupdate').addEventListener('click', () => send({ t: 'shield.update' }));
  $('customsave').addEventListener('click', () => send({ t: 'shield.custom', value: $('customlists').value }));
  $('bmexport').addEventListener('click', () => send({ t: 'bm.export' }));
  $('bmimport').addEventListener('click', () => send({ t: 'bm.import' }));
  $('afopen').addEventListener('click', () => send({ t: 'autofill.open' }));
  $('engadd').addEventListener('click', () => {
    send({ t: 'engine.add', name: $('engname').value.trim(), kw: $('engkw').value.trim(), url: $('engurl').value.trim() });
    $('engname').value = ''; $('engkw').value = ''; $('engurl').value = '';
  });
  $('clear').addEventListener('click', () => {
    const what = [...document.querySelectorAll('#clearbox input:checked')].map((c) => c.value);
    if (!what.length) return;
    if (confirm('선택한 항목을 지울까요? (되돌릴 수 없음)')) send({ t: 'data.clear', what });
  });
  document.querySelectorAll('#exitbox input').forEach((c) => c.addEventListener('change', () => {
    const what = [...document.querySelectorAll('#exitbox input:checked')].map((x) => x.value);
    send({ t: 'settings.set', key: 'clear_what', value: what.join(',') });
  }));
  $('offclear').addEventListener('click', () => send({ t: 'settings.set', key: 'shield_off', value: '' }));
  on('settings', (d) => { st = d; render(); });
  send({ t: 'settings.get' });
})();
