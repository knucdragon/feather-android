// 깃털 안드로이드 — 페이지별 손질과 안드로이드 설정 화면
'use strict';
(() => {
  const wv = window.chrome && window.chrome.webview;
  const send = (m) => wv && wv.postMessage(m);
  const handlers = {};
  const on = (t, f) => { (handlers[t] = handlers[t] || []).push(f); };
  wv && wv.addEventListener('message', (e) => { const d = e.data; if (d && handlers[d.t]) handlers[d.t].forEach((f) => f(d)); });
  const $ = (id) => document.getElementById(id);
  const page = document.body.dataset.page;
  const lead = document.querySelector('.lead');

  if (page === 'history' && lead) lead.textContent = '최근 90일 기록을 이 폰에만 보관함';
  if (page === 'bookmarks' && lead) lead.textContent = '메뉴 ⋮ › ☆ 로 지금 페이지 추가';

  if (page !== 'asettings') return;

  // ── 안드로이드 설정 ─────────────────────────────
  let st = null;
  function render() {
    if (!st) return;
    document.querySelectorAll('.seg[data-key]').forEach((seg) => {
      const v = String(st.s[seg.dataset.key]);
      seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === v));
    });
    $('ver').textContent = `깃털 ${st.version}`;
    $('engine').textContent = `웹 엔진 ${st.engine}`;
    $('blocked').textContent = st.blockedTotal > 0 ? `지금까지 ${st.blockedTotal.toLocaleString('ko-KR')}개 막음` : '아직 막은 것 없음';
    $('defstate').textContent = st.isDefault ? '깃털이 기본 브라우저임' : '다른 브라우저가 기본으로 설정돼 있음';
    $('setdef').classList.toggle('hidden', !!st.isDefault);
    $('mailurl').value = st.s.mail_url;
    $('gmailrow').classList.toggle('hidden', !st.gmailInstalled);
    const off = st.shieldOff || [];
    $('offlist').textContent = off.length ? `차단을 끈 사이트: ${off.join(', ')}` : '';
    $('offlist').parentElement.classList.toggle('hidden', !off.length);
  }
  document.querySelectorAll('.seg[data-key]').forEach((seg) => seg.addEventListener('click', (e) => {
    const b = e.target.closest('button');
    if (!b) return;
    send({ t: 'settings.set', key: seg.dataset.key, value: b.dataset.v });
  }));
  $('mailsave').addEventListener('click', () => send({ t: 'settings.set', key: 'mail_url', value: $('mailurl').value.trim() }));
  $('setdef').addEventListener('click', () => send({ t: 'browser.default' }));
  $('clear').addEventListener('click', () => {
    const what = [...document.querySelectorAll('#clearbox input:checked')].map((c) => c.value);
    if (!what.length) return;
    if (confirm('선택한 항목을 지울까요? (되돌릴 수 없음)')) send({ t: 'data.clear', what });
  });
  $('offclear').addEventListener('click', () => send({ t: 'settings.set', key: 'shield_off', value: '' }));
  on('settings', (d) => { st = d; render(); });
  on('toast', (d) => {
    const t = $('toast');
    t.textContent = d.text;
    t.classList.add('show');
    clearTimeout(t._t);
    t._t = setTimeout(() => t.classList.remove('show'), 1800);
  });
  send({ t: 'settings.get' });
})();
