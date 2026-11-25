// 깃털 내부 페이지 공용 스크립트 — 데이터는 textContent로만 넣어 페이지 주입 공격을 막음
'use strict';
(() => {
  const wv = window.chrome && window.chrome.webview;
  const send = (m) => wv && wv.postMessage(m);
  const handlers = {};
  const on = (t, f) => { (handlers[t] = handlers[t] || []).push(f); };
  wv && wv.addEventListener('message', (e) => {
    const d = e.data;
    if (d && handlers[d.t]) handlers[d.t].forEach((f) => f(d));
  });
  const $ = (id) => document.getElementById(id);
  const h = (tag, attrs, ...kids) => {
    const el = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (k === 'class') el.className = v;
      else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
      else if (v !== undefined && v !== null) el.setAttribute(k, v);
    }
    for (const k of kids.flat()) if (k !== null && k !== undefined) el.append(k);
    return el;
  };
  const toast = (msg) => {
    const t = $('toast');
    if (!t) return;
    t.textContent = msg;
    t.classList.add('show');
    clearTimeout(toast._t);
    toast._t = setTimeout(() => t.classList.remove('show'), 1800);
  };
  const prettySite = (origin) => origin.replace(/^https:\/\//, '').replace(/^http:\/\//, 'http://');
  const date = (unix) => {
    if (!unix) return '';
    const d = new Date(unix * 1000);
    return `${d.getFullYear()}.${String(d.getMonth() + 1).padStart(2, '0')}.${String(d.getDate()).padStart(2, '0')}`;
  };
  const loginButtons = () => h('div', { class: 'btns' },
    h('button', { class: 'btn kakao', onclick: () => send({ t: 'account.login', provider: 'kakao' }) }, '카카오로 로그인'),
    h('button', { class: 'btn naver', onclick: () => send({ t: 'account.login', provider: 'naver' }) }, '네이버로 로그인'),
    h('button', { class: 'btn google', onclick: () => send({ t: 'account.login', provider: 'google' }) }, '구글로 로그인'));

  const page = document.body.dataset.page;

  // ── 새 탭 (첫 화면 바로 가기) ─────────────────────────
  if (page === 'newtab') {
    $('f').addEventListener('submit', (e) => {
      e.preventDefault();
      const text = $('q').value.trim();
      if (text) send({ t: 'open.text', text });
    });
    $('mail').addEventListener('click', () => send({ t: 'mail.open' }));
    // 회사 메일 ▾ — 다른 아이디로 열기 (고른 아이디는 다음부터 한 번에)
    let mailAccs = [];
    let mailDef = '';
    const EMAIL_RE = /^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/;
    function renderMailAccs() {
      const box = $('mailaccs');
      box.textContent = '';
      // 맨 위: 계정 고르기 화면 (★이면 '회사 메일' 단추가 매번 계정을 물음)
      const rows = [{ acc: '', emoji: '📮', text: '계정 고르기 화면' }].concat(mailAccs.map((a) => ({ acc: a, emoji: '👤', text: a })));
      for (const r of rows) {
        const on = r.acc === mailDef;
        const star = h('button', { class: 'mm-star' + (on ? ' on' : ''), 'data-def': r.acc, 'aria-pressed': on ? 'true' : 'false',
          title: on ? "'회사 메일' 단추로 바로 열림" : "'회사 메일' 단추로 바로 열기", 'aria-label': `${r.text} — '회사 메일' 단추로 바로 열기` }, on ? '★' : '☆');
        const row = h('div', { class: 'mm-row' + (on ? ' def' : '') },
          h('button', { role: 'menuitem', class: 'mm-acc', 'data-acc': r.acc }, h('span', { class: 'emoji' }, r.emoji), h('span', { class: 'mm-t' }, r.text)), star);
        if (r.acc) row.append(h('button', { class: 'mm-x', title: '목록에서 빼기', 'aria-label': `${r.acc} 목록에서 빼기`, 'data-rm': r.acc }, '×'));
        else row.append(h('span', { class: 'mm-x-gap' }));
        box.append(row);
      }
    }
    function showMailMenu() {
      const m = $('mailmenu');
      $('mailerr').classList.add('hidden');
      $('mailid').value = '';
      m.classList.remove('hidden');
      const r = $('mailwrap').getBoundingClientRect();
      const w = m.getBoundingClientRect().width;
      m.style.left = Math.max(8, Math.min(r.left, window.innerWidth - w - 8)) + 'px';
      m.style.top = (r.bottom + 6) + 'px';
      $('mailmore').setAttribute('aria-expanded', 'true');
      (m.querySelector('.mm-acc') || $('mailid')).focus();
    }
    function hideMailMenu() { $('mailmenu').classList.add('hidden'); $('mailmore').setAttribute('aria-expanded', 'false'); }
    $('mailmore').addEventListener('click', (e) => { e.stopPropagation(); $('mailmenu').classList.contains('hidden') ? showMailMenu() : hideMailMenu(); });
    $('mail').addEventListener('contextmenu', (e) => { e.preventDefault(); showMailMenu(); });
    $('mailmenu').addEventListener('click', (e) => {
      const rm = e.target.closest('[data-rm]');
      if (rm) {
        const a = rm.dataset.rm;
        mailAccs = mailAccs.filter((x) => x !== a);
        if (mailDef === a) mailDef = '';
        renderMailAccs();
        send({ t: 'mail.remove', account: a });
        return;
      }
      const st = e.target.closest('[data-def]');
      if (st) {
        mailDef = st.dataset.def;
        renderMailAccs();
        send({ t: 'mail.default', account: mailDef });
        return;
      }
      const b = e.target.closest('.mm-acc');
      if (!b) return;
      hideMailMenu();
      send(b.dataset.acc ? { t: 'mail.open', account: b.dataset.acc } : { t: 'mail.choose' });
    });
    $('mailadd').addEventListener('submit', (e) => {
      e.preventDefault();
      const v = $('mailid').value.trim();
      if (!EMAIL_RE.test(v)) { $('mailerr').classList.remove('hidden'); $('mailid').focus(); return; }
      hideMailMenu();
      send({ t: 'mail.add', account: v });
    });
    $('pw').addEventListener('click', () => send({ t: 'open.text', text: 'feather://passwords' }));
    $('bmk').addEventListener('click', () => send({ t: 'open.text', text: 'feather://bookmarks' }));
    $('hist').addEventListener('click', () => send({ t: 'open.text', text: 'feather://history' }));
    $('set').addEventListener('click', () => send({ t: 'open.text', text: 'feather://settings' }));

    const ENG = { '네이버': ['N', '#03C75A'], '구글': ['G', '#4285F4'], '다음': ['D', '#FF5A4A'], 'Bing': ['B', '#0C8484'] };
    let data = { tiles: [], max: 120 };
    let pageNo = 0;
    let menuFor = null;
    let editing = null;

    function grid() {
      // 폰처럼 좁은 화면: 한 줄 4~5칸, 남은 높이만큼 줄 수
      if (window.innerWidth < 600) {
        const cols = window.innerWidth >= 480 ? 5 : 4;
        const tw = Math.max(64, Math.floor((window.innerWidth - 24 - (cols - 1) * 4) / cols));
        const top = $('tiles').getBoundingClientRect().top || 220;
        const rowH = tw + 22;
        const rows = Math.max(2, Math.min(6, Math.floor((window.innerHeight - top - 64 + 14) / (rowH + 14))));
        return { cols, rows, per: cols * rows, tw };
      }
      const w = Math.min(window.innerWidth, 1100);
      const cols = Math.max(3, Math.min(7, Math.floor((w - 40) / 116)));
      const rows = window.innerHeight < 620 ? 2 : 3;
      return { cols, rows, per: cols * rows, tw: 104 };
    }
    function pageCount() {
      return Math.max(1, Math.ceil((data.tiles.length + extraTiles().length) / grid().per));
    }
    function turnPage(delta) {
      const next = Math.max(0, Math.min(pageCount() - 1, pageNo + delta));
      if (next !== pageNo) { pageNo = next; render(); }
    }
    function iconEl(t) {
      const box = h('div', { class: 'ic' });
      const letterTile = () => {
        box.textContent = '';
        box.classList.add('letter');
        box.append(h('span', { class: 'lt', style: `background:${t.color}` }, t.letter));
      };
      if (t.icon) {
        const img = h('img', { src: t.icon, alt: '', draggable: 'false' });
        img.onload = () => { if (img.naturalWidth < 28) img.classList.add('small'); };
        img.onerror = letterTile;
        box.append(img);
      } else letterTile();
      return box;
    }
    function tileEl(t) {
      const el = h('div', { class: 'tile', role: 'listitem', tabindex: '0', title: `${t.title}\n${t.url}`, 'data-id': t.id },
        iconEl(t), h('div', { class: 'lb' }, t.title));
      let hoverT = 0, hovered = false;
      const hover = () => { if (!hovered) { hovered = true; send({ t: 'ntp.hover', url: t.url }); } };
      el.addEventListener('pointerenter', (e) => { if (e.pointerType === 'mouse') hoverT = setTimeout(hover, 150); });
      el.addEventListener('pointerleave', () => { clearTimeout(hoverT); hovered = false; });
      el.addEventListener('pointerdown', (e) => {
        el._touch = e.pointerType === 'touch';
        el._dragged = false; // 길게 누른 뒤에는 클릭이 오지 않으므로 누를 때마다 새로
        if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey) hover();
        if (e.button === 0) dragStart(e, el, t);
      });
      el.addEventListener('click', (e) => {
        if (el._dragged) { el._dragged = false; return; }
        open(t, e.ctrlKey || e.metaKey ? 'bg' : e.shiftKey ? 'fg' : '');
      });
      el.addEventListener('auxclick', (e) => { if (e.button === 1) { e.preventDefault(); open(t, 'bg'); } });
      el.addEventListener('mousedown', (e) => { if (e.button === 1) e.preventDefault(); });
      el.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') open(t, e.ctrlKey ? 'bg' : '');
        else if (e.key === 'Delete') remove(t);
        else if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) { const r = el.getBoundingClientRect(); showMenu(t, r.left + 20, r.bottom - 10); e.preventDefault(); }
      });
      el.addEventListener('contextmenu', (e) => {
        e.preventDefault();
        if (!el._touch) showMenu(t, e.clientX, e.clientY);  // 손가락은 길게 누르기 처리에서 (아래 touchStart)
      });
      return el;
    }
    function open(t, mode) {
      if (mode) send({ t: 'ntp.open', url: t.url, newTab: true, background: mode === 'bg' });
      else send({ t: 'ntp.open', url: t.url });
    }
    // 바로 가기 뒤에 붙는 타일: 추가, (바로 가기가 적을 때) 웨일·크롬에서 가져오기
    function extraTiles() {
      const n = data.tiles.length;
      const out = [];
      if (n < data.max) out.push(h('div', { class: 'tile add', role: 'listitem', tabindex: '0', title: '바로 가기 추가', onclick: () => openDlg(null),
        onkeydown: (e) => { if (e.key === 'Enter') openDlg(null); } }, h('div', { class: 'ic' }, h('span', { class: 'plus' }, '+')), h('div', { class: 'lb' }, '추가')));
      if (n < 8 && data.canImport !== false) out.push(h('div', { class: 'tile add imp', role: 'listitem', tabindex: '0', title: '웨일·크롬 새 탭에 등록한 바로 가기 가져오기', onclick: () => openImport(),
        onkeydown: (e) => { if (e.key === 'Enter') openImport(); } }, h('div', { class: 'ic' }, h('span', { class: 'emoji imp-emoji' }, '📥')), h('div', { class: 'lb' }, '웨일·크롬에서 가져오기')));
      return out;
    }
    function render() {
      const g = grid();
      const box = $('tiles');
      const n = data.tiles.length;
      const extra = extraTiles();
      const total = n + extra.length;
      // 한 줄도 안 차면 있는 만큼만 칸을 만들어 가운데에 오게
      box.style.gridTemplateColumns = `repeat(${Math.max(1, Math.min(g.cols, total))}, ${g.tw}px)`;
      box.style.setProperty('--tw', g.tw + 'px');
      const pages = Math.max(1, Math.ceil(total / g.per));
      pageNo = Math.min(pageNo, pages - 1);
      box.textContent = '';
      const from = pageNo * g.per;
      for (let i = from; i < Math.min(total, from + g.per); i++) {
        box.append(i < n ? tileEl(data.tiles[i]) : extra[i - n]);
      }
      const dots = $('dots');
      dots.textContent = '';
      if (pages > 1) for (let p = 0; p < pages; p++) {
        dots.append(h('button', { class: 'dot' + (p === pageNo ? ' on' : ''), role: 'tab', 'aria-selected': p === pageNo ? 'true' : 'false', 'aria-label': `${p + 1}쪽`, onclick: () => { pageNo = p; render(); } }));
      }
    }
    function applyBg(bg) {
      document.body.classList.remove('bg-image', 'bg-gradient', 'bg-none');
      document.body.classList.add('bg-' + (bg && bg.kind || 'gradient'));
      $('bg').style.backgroundImage = bg && bg.kind === 'image' ? `url("${bg.url}")` : '';
      document.querySelectorAll('.pop-btn').forEach((b) => b.classList.toggle('on', b.dataset.bg === (bg && bg.kind === 'image' ? 'pick' : bg && bg.kind)));
    }
    on('ntp', (d) => {
      data = d;
      const e = ENG[d.engine] || ['🔍', 'var(--accent)'];
      $('eng').textContent = e[0];
      $('eng').style.background = e[1];
      $('q').placeholder = `${d.engine} 검색 또는 주소 입력`;
      applyBg(d.bg);
      mailAccs = d.mailAccounts || [];
      mailDef = d.mailDefault || '';
      renderMailAccs();
      render();
    });
    on('ntp.error', (d) => {
      if (!$('dlgback').classList.contains('hidden')) { $('derr').textContent = d.text; $('derr').classList.remove('hidden'); }
      else toast(d.text);
    });
    on('ntp.toast', (d) => toast(d.text));

    // 오른쪽 단추 메뉴
    function showMenu(t, x, y) {
      menuFor = t;
      const m = $('menu');
      m.classList.remove('hidden');
      const r = m.getBoundingClientRect();
      m.style.left = Math.min(x, window.innerWidth - r.width - 8) + 'px';
      m.style.top = Math.min(y, window.innerHeight - r.height - 8) + 'px';
      m.querySelector('button').focus();
    }
    function hideMenu() { $('menu').classList.add('hidden'); menuFor = null; }
    $('menu').addEventListener('click', (e) => {
      const b = e.target.closest('button');
      if (!b || !menuFor) return;
      const t = menuFor;
      hideMenu();
      if (b.dataset.act === 'newtab') open(t, 'fg');
      else if (b.dataset.act === 'edit') openDlg(t);
      else if (b.dataset.act === 'remove') remove(t);
    });
    function undoToast(text, msg, ms) {
      const tb = $('toast');
      tb.textContent = '';
      tb.append(h('span', null, text), h('button', { class: 'undo', onclick: () => { send(msg); tb.classList.remove('show'); } }, '되돌리기'));
      tb.classList.add('show');
      clearTimeout(toast._t);
      toast._t = setTimeout(() => tb.classList.remove('show'), ms || 5000);
    }
    function remove(t) {
      send({ t: 'ntp.remove', id: t.id });
      undoToast(`'${t.title}' 삭제함`, { t: 'ntp.undo' });
    }

    // 웨일·크롬에서 가져오기
    const BROWSER_ICON = { whale: '🐳', chrome: '🌐' };
    function openImport() {
      $('pop').classList.add('hidden');
      const list = $('implist');
      list.textContent = '';
      list.append(h('p', { class: 'imp-empty' }, '찾는 중…'));
      $('imprepl').classList.add('hidden');
      $('imprep').checked = false;
      impCount();
      $('impback').classList.remove('hidden');
      $('impclose').focus();
      send({ t: 'ntp.sources' });
    }
    function closeImport() { $('impback').classList.add('hidden'); }
    function impChecked() { return [...document.querySelectorAll('#implist .imp-chk:checked')].map((c) => c.value); }
    function impCount() {
      const n = impChecked().length;
      $('impgo').disabled = n === 0;
      $('impgo').textContent = n > 1 ? `${n}곳 가져오기` : '가져오기';
    }
    $('impgo').addEventListener('click', () => {
      const keys = impChecked();
      if (!keys.length) return;
      send({ t: 'ntp.import', keys, replace: $('imprep').checked });
      closeImport();
    });
    on('ntp.sources', (d) => {
      const list = $('implist');
      list.textContent = '';
      if (!d.list.length) {
        list.append(h('p', { class: 'imp-empty' }, '가져올 바로 가기를 찾지 못함 — 이 PC의 웨일·크롬 새 탭에 등록한 바로 가기가 없음'));
        impCount();
        return;
      }
      // 처음에는 직접 등록한 바로 가기 한 곳만 골라 둠 (자주 가는 사이트는 원하면 추가로)
      const pre = (d.list.find((s) => !s.frequent) || d.list[0]).key;
      for (const s of d.list) {
        const what = `${s.frequent ? '자주 가는 사이트' : '바로 가기'} ${s.count}개`;
        const more = s.count > s.sample.length ? ' …' : '';
        const chk = h('input', { type: 'checkbox', class: 'imp-chk', value: s.key, 'aria-label': s.label });
        chk.checked = s.key === pre;
        chk.addEventListener('change', impCount);
        list.append(h('label', { class: 'imp-row', role: 'listitem' },
          chk,
          h('span', { class: 'imp-ic emoji', 'aria-hidden': 'true' }, BROWSER_ICON[s.browser] || '🧭'),
          h('div', { class: 'imp-tx' }, h('b', null, s.label), h('span', { class: 'imp-what' }, what), h('span', { class: 'imp-sample' }, s.sample.join(', ') + more))));
      }
      impCount();
      if (d.have > 0) {
        $('imprept').textContent = `지금 바로 가기 ${d.have}개를 비우고 가져온 순서 그대로`;
        $('imprepl').classList.remove('hidden');
      }
      $('impgo').focus();
    });
    on('ntp.imported', (d) => {
      pageNo = 0;
      if (d.undo) undoToast(d.text, { t: 'ntp.importUndo' }, 8000);
      else toast(d.text);
    });
    $('import').addEventListener('click', openImport);
    $('impclose').addEventListener('click', closeImport);
    $('impback').addEventListener('mousedown', (e) => { if (e.target === $('impback')) closeImport(); });

    // 추가·편집 창
    function openDlg(t) {
      editing = t;
      $('dlgt').textContent = t ? '바로 가기 편집' : '바로 가기 추가';
      $('dname').value = t ? t.title : '';
      $('durl').value = t ? t.url : '';
      $('derr').classList.add('hidden');
      $('dlgback').classList.remove('hidden');
      (t ? $('dname') : $('durl')).focus();
    }
    function closeDlg() { $('dlgback').classList.add('hidden'); editing = null; }
    $('dcancel').addEventListener('click', closeDlg);
    $('dlgback').addEventListener('mousedown', (e) => { if (e.target === $('dlgback')) closeDlg(); });
    $('dlg').addEventListener('submit', (e) => {
      e.preventDefault();
      const title = $('dname').value.trim(), url = $('durl').value.trim();
      if (!url) return;
      send(editing ? { t: 'ntp.edit', id: editing.id, title, url } : { t: 'ntp.add', title, url });
      closeDlg();
    });

    // 꾸미기
    $('custom').addEventListener('click', (e) => { e.stopPropagation(); $('pop').classList.toggle('hidden'); });
    document.querySelectorAll('.pop-btn').forEach((b) => b.addEventListener('click', () => send({ t: 'ntp.bg', kind: b.dataset.bg })));
    $('fill').addEventListener('click', () => { send({ t: 'ntp.fill' }); $('pop').classList.add('hidden'); });
    $('addtile').addEventListener('click', () => { $('pop').classList.add('hidden'); openDlg(null); });
    document.addEventListener('mousedown', (e) => {
      if (!e.target.closest('#menu')) hideMenu();
      if (!e.target.closest('#mailmenu') && !e.target.closest('#mailwrap')) hideMailMenu();
      if (!e.target.closest('#pop') && !e.target.closest('#custom')) $('pop').classList.add('hidden');
    });
    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') { hideMenu(); hideMailMenu(); closeDlg(); closeImport(); $('pop').classList.add('hidden'); }
      if (document.activeElement && /INPUT|TEXTAREA/.test(document.activeElement.tagName)) return;
      if (e.key === 'PageDown') { pageNo++; render(); }
      if (e.key === 'PageUp') { pageNo = Math.max(0, pageNo - 1); render(); }
    });
    let wheelAt = 0;
    $('tiles').addEventListener('wheel', (e) => {
      const now = Date.now();
      if (now - wheelAt < 350 || Math.abs(e.deltaY) < 20) return;
      wheelAt = now;
      turnPage(e.deltaY > 0 ? 1 : -1);
    }, { passive: true });
    // 손가락으로 바로 가기 사이 빈 곳을 옆으로 밀면 쪽 넘김 (바로 가기 위는 touchStart에서)
    document.querySelector('.tiles-wrap').addEventListener('pointerdown', (e) => {
      if (e.pointerType !== 'touch' || e.target.closest('.tile')) return;
      const sx = e.clientX, sy = e.clientY, id = e.pointerId;
      const up = (ev) => {
        if (ev.pointerId !== id) return;
        window.removeEventListener('pointerup', up);
        window.removeEventListener('pointercancel', up);
        swipe(ev.clientX - sx, ev.clientY - sy);
      };
      window.addEventListener('pointerup', up);
      window.addEventListener('pointercancel', up);
    });
    function swipe(dx, dy) {
      if (Math.abs(dx) > 50 && Math.abs(dx) > Math.abs(dy) * 1.5) turnPage(dx < 0 ? 1 : -1);
    }
    let rz = 0;
    window.addEventListener('resize', () => { clearTimeout(rz); rz = setTimeout(render, 120); });

    // 끌어서 순서 바꾸기
    function makeGhost(el, sx, sy) {
      const r = el.getBoundingClientRect();
      const ghost = el.cloneNode(true);
      ghost.classList.add('ghost');
      ghost.classList.remove('held');
      ghost.style.left = r.left + 'px'; ghost.style.top = r.top + 'px';
      ghost._dx = sx - r.left; ghost._dy = sy - r.top;
      document.body.append(ghost);
      el.classList.add('dragging');
      return ghost;
    }
    function dragOver(ghost, el, ev) {
      ghost.style.left = (ev.clientX - ghost._dx) + 'px';
      ghost.style.top = (ev.clientY - ghost._dy) + 'px';
      ghost.hidden = true;
      const under = document.elementFromPoint(ev.clientX, ev.clientY);
      ghost.hidden = false;
      const tile = under && under.closest('.tile:not(.add)');
      document.querySelectorAll('.tile.drop').forEach((x) => x.classList.remove('drop'));
      const over = tile && tile !== el ? tile : null;
      if (over) over.classList.add('drop');
      return over;
    }
    function dragEnd(ghost, el, t, over) {
      ghost.remove();
      el.classList.remove('dragging');
      document.querySelectorAll('.tile.drop').forEach((x) => x.classList.remove('drop'));
      if (!over) return;
      const to = data.tiles.findIndex((x) => x.id === over.dataset.id);
      if (to < 0) return;
      // 화면에서 먼저 옮겨 보여 주고 본체에 저장
      const from = data.tiles.findIndex((x) => x.id === t.id);
      const [m] = data.tiles.splice(from, 1);
      data.tiles.splice(to, 0, m);
      render();
      send({ t: 'ntp.move', id: t.id, index: to });
    }
    // 손가락: 톡 누르면 열기, 옆으로 밀면 쪽 넘김, 길게 누르고 떼면 메뉴, 길게 누른 채 움직이면 순서 바꾸기
    function touchStart(e, el, t) {
      const sx = e.clientX, sy = e.clientY, id = e.pointerId;
      let mode = '', ghost = null, over = null;
      const hold = setTimeout(() => { if (!mode) { mode = 'hold'; el.classList.add('held'); } }, 450);
      const move = (ev) => {
        if (ev.pointerId !== id) return;
        const d = Math.abs(ev.clientX - sx) + Math.abs(ev.clientY - sy);
        if (!mode) {
          if (d > 10) { clearTimeout(hold); mode = 'swipe'; el._dragged = true; }
          return;
        }
        if (mode === 'hold') {
          if (d < 8) return;
          mode = 'drag';
          el.classList.remove('held');
          ghost = makeGhost(el, sx, sy);
        }
        if (mode === 'drag') over = dragOver(ghost, el, ev);
      };
      const up = (ev) => {
        if (ev.pointerId !== id) return;
        clearTimeout(hold);
        window.removeEventListener('pointermove', move);
        window.removeEventListener('pointerup', up);
        window.removeEventListener('pointercancel', up);
        el.classList.remove('held');
        if (mode === 'swipe') swipe(ev.clientX - sx, ev.clientY - sy);
        else if (mode === 'hold' && ev.type === 'pointerup') {
          el._dragged = true;
          const r = el.getBoundingClientRect();
          showMenu(t, r.left + 8, r.bottom - 4);
        } else if (mode === 'drag') { el._dragged = true; dragEnd(ghost, el, t, over); }
      };
      window.addEventListener('pointermove', move);
      window.addEventListener('pointerup', up);
      window.addEventListener('pointercancel', up);
    }
    function dragStart(e, el, t) {
      if (e.pointerType === 'touch') return touchStart(e, el, t);
      const sx = e.clientX, sy = e.clientY;
      let ghost = null, over = null;
      const move = (ev) => {
        if (!ghost) {
          if (Math.abs(ev.clientX - sx) + Math.abs(ev.clientY - sy) < 7) return;
          el._dragged = true;
          ghost = makeGhost(el, sx, sy);
        }
        over = dragOver(ghost, el, ev);
      };
      const up = () => {
        window.removeEventListener('pointermove', move);
        window.removeEventListener('pointerup', up);
        if (!ghost) return;
        dragEnd(ghost, el, t, over);
      };
      window.addEventListener('pointermove', move);
      window.addEventListener('pointerup', up);
    }

    send({ t: 'ntp.get' });
  }

  // ── 비밀번호 관리 ─────────────────────────────────────
  if (page === 'passwords') {
    let data = { entries: [], never: [], account: null };
    const revealed = new Map();

    function renderAccount() {
      const box = $('acct');
      box.textContent = '';
      const a = data.account;
      if (a) {
        box.append(
          h('h2', null, h('span', { class: 'emoji' }, '👤'), '깃털 계정'),
          h('div', { class: 'row' },
            h('div', { class: 'grow' }, h('div', { class: 'pw-site' }, a.name), h('div', { class: 'muted' }, `${a.label} 계정${a.email ? ' · ' + a.email : ''}`)),
            h('button', { class: 'btn', onclick: () => send({ t: 'account.logout' }) }, '로그아웃')));
      } else {
        box.append(
          h('h2', null, h('span', { class: 'emoji' }, '🔒'), '금고가 잠겨 있음'),
          h('p', { class: 'muted', style: 'margin-top:-6px' }, '깃털 계정으로 로그인하면 계정별 비밀번호 금고가 열림'),
          loginButtons());
      }
      $('vault-card').classList.toggle('hidden', !a);
      $('never-card').classList.toggle('hidden', !a || data.never.length === 0);
    }

    function renderList() {
      const q = $('filter').value.trim().toLowerCase();
      const list = $('list');
      list.textContent = '';
      const items = data.entries.filter((e) => !q || e.origin.toLowerCase().includes(q) || e.user.toLowerCase().includes(q));
      $('count').textContent = data.entries.length ? `${data.entries.length}개` : '';
      if (!items.length) {
        list.append(h('div', { class: 'empty' }, h('span', { class: 'emoji' }, q ? '🔍' : '🗝️'),
          q ? '검색 결과가 없음' : '아직 저장된 비밀번호가 없음 — 로그인할 때 저장 여부를 물어봄'));
        return;
      }
      for (const e of items) {
        const pass = h('div', { class: 'pw-pass' }, revealed.get(e.id) || '••••••••••');
        const reveal = h('button', { class: 'btn sm', onclick: () => {
          if (revealed.has(e.id)) { revealed.delete(e.id); pass.textContent = '••••••••••'; reveal.textContent = '보기'; }
          else send({ t: 'pw.reveal', id: e.id });
        } }, revealed.has(e.id) ? '숨기기' : '보기');
        list.append(h('div', { class: 'row' },
          h('div', { class: 'grow' },
            h('div', { class: 'pw-site' }, prettySite(e.origin)),
            h('div', { class: 'pw-user' }, `${e.user || '(아이디 없음)'} · ${date(e.updated)}`)),
          pass, reveal,
          h('button', { class: 'btn sm', onclick: () => send({ t: 'pw.copy', id: e.id }) }, '복사'),
          h('button', { class: 'btn sm danger', onclick: () => {
            if (confirm(`${prettySite(e.origin)}의 ${e.user || ''} 비밀번호를 삭제할까요?`)) send({ t: 'pw.delete', id: e.id });
          } }, '삭제')));
      }
    }

    function renderNever() {
      const box = $('never');
      box.textContent = '';
      for (const o of data.never) {
        box.append(h('div', { class: 'row' }, h('div', { class: 'grow pw-site' }, prettySite(o)),
          h('button', { class: 'btn sm', onclick: () => send({ t: 'pw.neverRemove', origin: o }) }, '목록에서 빼기')));
      }
    }

    on('pw.list', (d) => {
      data = d;
      for (const id of [...revealed.keys()]) if (!d.entries.some((e) => e.id === id)) revealed.delete(id);
      renderAccount(); renderList(); renderNever();
    });
    on('pw.reveal', (d) => {
      revealed.set(d.id, d.pass);
      renderList();
      // 30초 뒤 자동으로 다시 가림
      setTimeout(() => { if (revealed.delete(d.id)) renderList(); }, 30000);
    });
    on('pw.copied', () => toast('복사함 — 45초 뒤 클립보드에서 지움'));
    on('pw.denied', () => toast('본인 확인이 취소되어 보여 주지 않음'));
    on('toast', (d) => toast(d.text));
    $('filter').addEventListener('input', renderList);
    send({ t: 'pw.list' });
  }

  // ── 방문 기록 ───────────────────────────────────────
  if (page === 'history') {
    let limit = 300;
    let timer = 0;
    const fmtDay = (unix) => {
      const d = new Date(unix * 1000);
      const today = new Date(); today.setHours(0, 0, 0, 0);
      const day = new Date(d); day.setHours(0, 0, 0, 0);
      const diff = Math.round((today - day) / 86400000);
      const base = `${d.getFullYear()}년 ${d.getMonth() + 1}월 ${d.getDate()}일 (${'일월화수목금토'[d.getDay()]})`;
      return diff === 0 ? `오늘 · ${base}` : diff === 1 ? `어제 · ${base}` : base;
    };
    const fmtTime = (unix) => {
      const d = new Date(unix * 1000);
      return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
    };
    const query = () => send({ t: 'hist.query', q: $('q').value.trim(), limit });
    on('hist.list', (d) => {
      const list = $('list');
      list.textContent = '';
      if (!d.items.length) {
        list.append(h('div', { class: 'empty' }, h('span', { class: 'emoji' }, d.q ? '🔍' : '🕘'), d.q ? '검색 결과가 없음' : '방문 기록이 없음'));
      }
      let curDay = '', box = null;
      for (const it of d.items) {
        const day = fmtDay(it.time);
        if (day !== curDay) {
          curDay = day;
          list.append(h('div', { class: 'day' }, day));
          box = h('div', { class: 'list-card' });
          list.append(box);
        }
        const row = h('div', { class: 'item' },
          h('div', { class: 'time' }, fmtTime(it.time)),
          h('div', { class: 'main', title: it.url, onclick: (e) => send({ t: 'open', url: it.url, newTab: e.ctrlKey || e.shiftKey }) },
            h('div', { class: 'ttl' }, it.title || it.url),
            h('div', { class: 'url' }, it.url + (it.visits > 1 ? ` · ${it.visits}회 방문` : ''))),
          h('div', { class: 'acts' },
            h('button', { class: 'btn sm', title: '새 탭에서 열기', onclick: () => send({ t: 'open', url: it.url, newTab: true }) }, '새 탭'),
            h('button', { class: 'btn sm danger', onclick: () => { send({ t: 'hist.remove', url: it.url }); row.remove(); } }, '삭제')));
        box.append(row);
      }
      $('more').classList.toggle('hidden', !d.more);
    });
    $('q').addEventListener('input', () => { clearTimeout(timer); limit = 300; timer = setTimeout(query, 120); });
    $('more').addEventListener('click', () => { limit += 300; query(); });
    $('clear').addEventListener('click', () => {
      if (confirm('방문 기록을 모두 삭제할까요? (즐겨찾기·비밀번호는 유지)')) { send({ t: 'hist.clear' }); setTimeout(query, 50); }
    });
    on('toast', (d) => toast(d.text));
    query();
  }

  // ── 즐겨찾기 관리 ─────────────────────────────────────
  if (page === 'bookmarks') {
    let data = { items: [], folders: [], barVisible: true, importable: {} };
    let editingId = null;
    const BROWSERS = [['whale', '웨일'], ['chrome', '크롬'], ['edge', '엣지']];

    function renderImports() {
      const box = $('imports');
      box.textContent = '';
      for (const [id, label] of BROWSERS) {
        const ok = data.importable && data.importable[id];
        const b = h('button', { class: 'btn sm', onclick: () => send({ t: 'bm.import', from: id }) }, `${label}에서 가져오기`);
        if (!ok) { b.disabled = true; b.title = `${label} 즐겨찾기 파일이 없음`; b.style.opacity = '.45'; }
        box.append(b);
      }
      document.querySelectorAll('#bar button').forEach((b) => b.classList.toggle('on', (b.dataset.v === '1') === !!data.barVisible));
    }

    function editRow(it) {
      const title = h('input', { class: 'input', value: it ? it.title : '', placeholder: '이름' });
      const url = h('input', { class: 'input mono', value: it ? it.url : '', placeholder: 'https://' });
      const folder = h('input', { class: 'input', value: it ? it.folder : '', placeholder: '폴더 (비우면 즐겨찾기 바)', list: 'folders' });
      const dl = h('datalist', { id: 'folders' }, data.folders.map((f) => h('option', { value: f })));
      const save = () => {
        if (it) send({ t: 'bm.update', id: it.id, title: title.value, url: url.value, folder: folder.value });
        else send({ t: 'bm.add', title: title.value, url: url.value, folder: folder.value });
        editingId = null;
      };
      [title, url, folder].forEach((i) => i.addEventListener('keydown', (e) => { if (e.key === 'Enter') save(); if (e.key === 'Escape') { editingId = null; renderList(); } }));
      setTimeout(() => (it ? title : url).focus(), 0);
      return h('div', { class: 'edit' }, title, url, folder, dl,
        h('div', { class: 'btns' }, h('button', { class: 'btn sm primary', onclick: save }, '저장'),
          h('button', { class: 'btn sm', onclick: () => { editingId = null; renderList(); } }, '취소')));
    }

    function renderList() {
      const q = $('q').value.trim().toLowerCase();
      const list = $('list');
      list.textContent = '';
      $('count').textContent = data.items.length ? `${data.items.length}개` : '';
      if (editingId === '__new') list.append(h('div', { class: 'list-card' }, editRow(null)));
      const groups = [['', data.rootLabel || '즐겨찾기 바'], ...data.folders.map((f) => [f, f])];
      let shown = 0;
      for (const [folder, label] of groups) {
        const items = data.items.filter((b) => b.folder === folder && (!q || b.title.toLowerCase().includes(q) || b.url.toLowerCase().includes(q)));
        if (!items.length) continue;
        shown += items.length;
        list.append(h('div', { class: 'folder-title' }, h('span', { class: 'emoji' }, folder ? '📁' : '⭐'), label, h('span', { class: 'muted' }, `${items.length}`)));
        const box = h('div', { class: 'list-card' });
        for (const it of items) {
          if (editingId === it.id) { box.append(editRow(it)); continue; }
          box.append(h('div', { class: 'item' },
            h('div', { class: 'main', title: it.url, onclick: (e) => send({ t: 'open', url: it.url, newTab: e.ctrlKey || e.shiftKey }) },
              h('div', { class: 'ttl' }, it.title), h('div', { class: 'url' }, it.url)),
            h('div', { class: 'acts' },
              h('button', { class: 'btn sm', title: '위로', onclick: () => send({ t: 'bm.move', id: it.id, delta: -1 }) }, '↑'),
              h('button', { class: 'btn sm', title: '아래로', onclick: () => send({ t: 'bm.move', id: it.id, delta: 1 }) }, '↓'),
              h('button', { class: 'btn sm', onclick: () => { editingId = it.id; renderList(); } }, '편집'),
              h('button', { class: 'btn sm danger', onclick: () => { if (confirm(`'${it.title}'을(를) 삭제할까요?`)) send({ t: 'bm.remove', id: it.id }); } }, '삭제'))));
        }
        list.append(box);
      }
      if (!shown && editingId !== '__new') {
        list.append(h('div', { class: 'empty' }, h('span', { class: 'emoji' }, q ? '🔍' : '⭐'),
          q ? '검색 결과가 없음' : (data.emptyHint || '아직 즐겨찾기가 없음 — 주소창의 ☆ 또는 Ctrl+D로 추가')));
      }
    }

    on('bm.list', (d) => { data = d; renderImports(); renderList(); });
    on('toast', (d) => toast(d.text));
    $('q').addEventListener('input', renderList);
    $('add').addEventListener('click', () => { editingId = '__new'; renderList(); });
    document.querySelectorAll('#bar button').forEach((b) => b.addEventListener('click', () => send({ t: 'bm.bar', visible: b.dataset.v === '1' })));
    send({ t: 'bm.list' });
  }

  // ── 확장 프로그램 ─────────────────────────────────────
  if (page === 'extensions') {
    const SOURCE = { chrome: '크롬 웹 스토어', edge: '엣지 추가 기능', file: '파일로 설치', unpacked: '직접 만든 확장', unknown: '출처 모름' };
    let data = { items: [], enabled: true, supported: true };

    function renderOff() {
      const off = $('off');
      const btns = $('off-btns');
      btns.textContent = '';
      const show = !data.enabled || !data.supported || data.restart;
      off.classList.toggle('hidden', !show);
      ['find', 'installed', 'dev'].forEach((id) => $(id).classList.toggle('dim', !data.enabled || !data.supported));
      if (!show) return;
      if (!data.supported) {
        $('off-title').textContent = '이 PC의 웹 엔진이 확장 프로그램을 지원하지 않음';
        $('off-text').textContent = 'Windows 업데이트로 Microsoft Edge WebView2 런타임을 최신으로 바꾸면 사용할 수 있음';
        return;
      }
      if (data.restart) {
        $('off-title').textContent = '다시 시작해야 적용됨';
        $('off-text').textContent = '확장 프로그램 사용 설정을 바꿨음 — 열린 탭은 다시 시작한 뒤 그대로 복원되지 않을 수 있음';
        btns.append(h('button', { class: 'btn primary', onclick: () => send({ t: 'ext.restart' }) }, '지금 다시 시작'));
        return;
      }
      $('off-title').textContent = '확장 프로그램이 꺼져 있음';
      $('off-text').textContent = '켜면 깃털 브라우저를 다시 시작한 뒤부터 확장을 쓸 수 있음';
      btns.append(h('button', { class: 'btn primary', onclick: () => send({ t: 'ext.enable', on: true }) }, '켜기'));
    }

    function item(it) {
      const icon = it.icon ? h('img', { class: 'ext-icon', src: it.icon, alt: '' }) : h('div', { class: 'ext-icon ph' }, h('span', { class: 'emoji' }, '🧩'));
      const toggle = h('div', { class: 'seg', role: 'group', 'aria-label': '사용' },
        h('button', { class: it.enabled ? 'on' : '', onclick: () => it.enabled || send({ t: 'ext.toggle', id: it.id, on: true }) }, '켜기'),
        h('button', { class: it.enabled ? '' : 'on', onclick: () => it.enabled && send({ t: 'ext.toggle', id: it.id, on: false }) }, '끄기'));
      const acts = h('div', { class: 'btns' });
      if (it.popup) acts.append(h('button', { class: 'btn sm', disabled: it.enabled ? null : '', onclick: () => send({ t: 'ext.popup', id: it.id }) }, '팝업 열기'));
      if (it.options) acts.append(h('button', { class: 'btn sm', onclick: () => send({ t: 'ext.options', id: it.id }) }, '옵션'));
      if (it.source === 'unpacked') {
        acts.append(h('button', { class: 'btn sm', onclick: () => send({ t: 'ext.reload', id: it.id }) }, '다시 불러오기'));
        if (it.popup) acts.append(h('button', { class: 'btn sm', title: '팝업 화면을 탭으로 열어 F12 개발자 도구로 확인', onclick: () => send({ t: 'ext.popupTab', id: it.id }) }, '팝업을 탭으로'));
        acts.append(h('button', { class: 'btn sm', onclick: () => send({ t: 'ext.folder', id: it.id }) }, '폴더 열기'));
      }
      acts.append(h('button', { class: 'btn sm danger', onclick: () => {
        const extra = it.source === 'unpacked' ? '\n(내 폴더의 파일은 지우지 않음)' : '';
        if (confirm(`'${it.name}'을(를) 삭제할까요?${extra}`)) send({ t: 'ext.remove', id: it.id });
      } }, '삭제'));
      const meta = [it.version ? `버전 ${it.version}` : '', SOURCE[it.source] || ''].filter(Boolean).join(' · ');
      return h('div', { class: 'ext-item' + (it.enabled ? '' : ' disabled') },
        icon,
        h('div', { class: 'ext-body' },
          h('div', { class: 'ext-name' }, it.name || it.id),
          h('div', { class: 'muted small' }, meta),
          it.description ? h('div', { class: 'ext-desc' }, it.description) : null,
          it.warnings && it.warnings.length ? h('div', { class: 'ext-perm' }, '권한: ' + it.warnings.join(' · ')) : null,
          it.shortPath ? h('div', { class: 'muted small mono', title: it.path }, it.shortPath) : null,
          h('div', { class: 'muted small mono ext-id' }, `ID ${it.id}`),
          acts),
        toggle);
    }

    function renderList() {
      const list = $('list');
      list.textContent = '';
      $('count').textContent = data.items.length ? `${data.items.length}개` : '';
      if (!data.items.length) {
        list.append(h('div', { class: 'empty' }, h('span', { class: 'emoji' }, '🧩'),
          data.enabled ? '아직 설치한 확장 프로그램이 없음 — 크롬 웹 스토어에서 찾아보기' : '확장 프로그램이 꺼져 있음'));
        return;
      }
      const box = h('div', { class: 'list-card' });
      data.items.forEach((it) => box.append(item(it)));
      list.append(box);
    }

    on('ext.list', (d) => { data = Object.assign({}, data, d); renderOff(); renderList(); });
    on('ext.restartNeeded', () => { data.restart = true; renderOff(); });
    on('toast', (d) => toast(d.text));
    $('cws').addEventListener('click', () => send({ t: 'ext.store', store: 'chrome' }));
    $('edge').addEventListener('click', () => send({ t: 'ext.store', store: 'edge' }));
    $('upd').addEventListener('click', () => { toast('스토어에서 최신 버전 확인 중'); send({ t: 'ext.update' }); });
    $('unpacked').addEventListener('click', () => send({ t: 'ext.loadUnpacked' }));
    $('file').addEventListener('click', () => send({ t: 'ext.installFile' }));
    send({ t: 'ext.list' });
  }

  // ── 메모리 사용량 ─────────────────────────────────────
  if (page === 'memory') {
    const ost = $('open_st');
    if (ost) ost.addEventListener('click', () => send({ t: 'open.text', text: 'feather://speedtest' }));
    const fmt = (mb) => (mb === null || mb === undefined) ? '—' : (mb >= 1024 ? `${(mb / 1024).toFixed(2)} GB` : `${Math.round(mb)} MB`);
    const STATE_EMOJI = { '보는 중': '👀', '대기': '⏸️', '메모리 낮춤': '🪶', '절전': '😴', '비움': '🫙' };
    function render(d) {
      $('total').textContent = fmt(d.totalMb);
      $('procs').textContent = d.processes ? `프로세스 ${d.processes}개` : '';
      if (d.system) { $('sys').textContent = `${d.system.load}%`; $('sysgb').textContent = `전체 ${d.system.totalGb} GB`; }
      $('start').textContent = d.uiReadyMs ? `${(d.uiReadyMs / 1000).toFixed(2)}초` : '—';
      $('start2').textContent = [d.envReadyMs ? `엔진 준비 ${(d.envReadyMs / 1000).toFixed(2)}초` : '', d.firstPageMs ? `첫 페이지 표시 ${(d.firstPageMs / 1000).toFixed(2)}초` : ''].filter(Boolean).join(' · ') || '창 표시까지';
      $('saved').textContent = `탭 ${d.discarded}개 비움`;
      $('saved2').textContent = `팝업 ${d.popups}개 차단`;
      $('err').classList.toggle('hidden', !d.error);
      $('err').textContent = d.error || '';
      const tabs = $('tabs');
      tabs.textContent = '';
      const list = d.tabs.slice().sort((a, b) => (b.mb || 0) - (a.mb || 0));
      for (const t of list) {
        tabs.append(h('div', { class: 'item' },
          h('div', { class: 'time', title: t.state }, h('span', { class: 'emoji' }, STATE_EMOJI[t.state] || '•')),
          h('div', { class: 'main' }, h('div', { class: 'ttl' }, (t.popup ? '[팝업] ' : '') + (t.title || '새 탭')), h('div', { class: 'url' }, `${t.state} · ${t.url || ''}`)),
          h('div', { class: 'mem' }, t.state === '비움' ? '0 MB' : fmt(t.mb)),
          h('div', { class: 'acts', style: 'opacity:1' }, t.canDiscard ? h('button', { class: 'btn sm', onclick: () => send({ t: 'mem.discard', id: t.id }) }, '메모리 비우기') : null)));
      }
      const others = $('others');
      others.textContent = '';
      for (const o of d.others.slice().sort((a, b) => b.mb - a.mb)) {
        others.append(h('div', { class: 'item' }, h('div', { class: 'main' }, h('div', { class: 'ttl' }, o.label), h('div', { class: 'url' }, `PID ${o.pid}`)), h('div', { class: 'mem' }, fmt(o.mb))));
      }
      const sp = d.speed;
      const spd = $('speed');
      if (sp && spd) {
        spd.textContent = '';
        const row = (k, v, note) => spd.append(h('div', { class: 'item' }, h('div', { class: 'main' }, h('div', { class: 'ttl' }, k), h('div', { class: 'url' }, note || '')), h('div', { class: 'mem' }, v)));
        row('새 탭 미리 준비', sp.spareOn ? `${sp.spareHits}회 사용` : '꺼짐',
          (sp.spareOn ? (sp.spareReady ? '지금 하나 준비됨' : '준비 중 또는 메모리 부족으로 쉼') : '') + (sp.createAvgMs !== null && sp.createAvgMs !== undefined ? ` · 미리 준비 없이 새로 만든 탭 ${sp.createN}개 평균 ${sp.createAvgMs}ms` : ''));
        row('주소창 미리 열기', sp.specOn ? `${sp.specUsed}회 사용` : '꺼짐', sp.specOn ? `미리 연 횟수 ${sp.specStarted}회 (Enter를 누르면 바로 바꿔 끼움)` : '');
        row('링크 미리 읽기', { off: '꺼짐', basic: '기본', eager: '적극' }[sp.links] || '기본', `미리 받은 문서로 연 페이지 ${sp.prefetch}개 · 미리 그려 둔 페이지로 연 페이지 ${sp.prerender}개`);
        if (sp.links !== 'off' && sp.spareOn) row('새 창 링크 미리 열기', `${sp.earlyUsed || 0}회 사용`, `누르기 시작하면 미리 준비한 웹뷰로 열기 시작 — 시작 ${sp.earlyStarted || 0}회 (떼지 않거나 페이지가 클릭을 막은 경우는 닫음)`);
        const pc = sp.pc;
        if (pc) {
          const per = pc.per || {};
          const part = (k, label) => (per[k] && per[k].sent ? `${label} ${per[k].hits}/${per[k].hits + per[k].misses}` : '');
          const parts = [part('link', '링크'), part('omni', '주소창')].filter(Boolean).join(' · ');
          const judged = pc.hits + pc.misses;
          let note = parts ? `적중 ${parts}` : '아직 미리 연결한 이동 없음';
          if (pc.coldAvg != null) note += ` · 적중하면 연결 맺기 약 ${Math.round(pc.coldAvg)}ms 줄어듦`;
          if (judged >= 5 && pc.hits === 0) note = '⚠️ 한 번도 쓰이지 않음 — 이 WebView2 런타임에서는 효과 없음 (설정에서 꺼도 됨)';
          row('미리 연결', pc.on ? (judged ? `${pc.hits}/${judged}회 적중` : `${pc.sent}회`) : '꺼짐', pc.on ? note : '');
        }
        row('동영상 자동 재생 막기', sp.apOn ? `${sp.ap || 0}개 막음` : '꺼짐', sp.apOn ? '누르기 전 저절로 재생하려던 동영상 (맨 위 문서만 셈) — 받는 데이터·디코딩 메모리를 아낌' : '');
        const backs = sp.back + sp.bfcache;
        row('뒤로·앞으로 가기 즉시 복원', backs ? `${sp.bfcache}/${backs}회` : '—',
          (sp.engine ? '엔진 가속 옵션 켜짐' : '엔진 가속 옵션 꺼짐') + (backs && !sp.bfcache ? ' · 즉시 복원이 한 번도 안 됨 — 이 WebView2 런타임이 지원하지 않는 것으로 보임' : ''));
      }
      const st = d.settings;
      const pol = $('policy');
      pol.textContent = '';
      [
        '세션 복원: 보이는 탭만 바로 읽고 나머지 탭은 누를 때 읽음',
        '안 보는 탭: 2분 뒤 엔진에 메모리 적게 쓰기 요청 (스크립트는 계속 동작)',
        st.sleep ? `안 보는 탭: ${st.sleep}분 뒤 절전 (스크립트 멈춤, 소리 나는 탭 제외)` : '절전: 꺼짐',
        st.discard ? `안 보는 탭: ${st.discard}분 뒤 메모리 비우기 (탭은 남고 누르면 다시 읽음)` : '오래된 탭 비우기: 꺼짐',
        st.saver ? 'PC 메모리 사용률이 85%를 넘으면 오래 안 본 탭부터 1분에 2개씩 비움' : '메모리 부족 시 자동 비우기: 꺼짐',
        '사용자가 누르지 않은 팝업 차단 · 추적 방지 ' + (st.tracking === 'strict' ? '엄격' : '균형'),
      ].forEach((x) => pol.append(h('li', null, x)));
    }
    on('mem.data', render);
    $('settings').addEventListener('click', () => send({ t: 'open.text', text: 'feather://settings#speed' }));
    send({ t: 'mem.get' });
    setInterval(() => { if (!document.hidden) send({ t: 'mem.get' }); }, 5000);
  }

  // ── 광고 차단 원인 찾기 (작은 창) ─────────────────────
  if (page === 'shield') {
    const kindName = { net: '막은 요청', css: '사이트 숨김', generic: '공통 숨김', js: '스크립트', tp: '추적 방지' };
    let last = null;
    const btn = (label, cls, fn) => h('button', { class: 'btn sm ' + (cls || ''), onclick: fn }, label);
    function render(d) {
      last = d;
      const body = $('d_body');
      body.textContent = '';
      $('d_site').textContent = d.site ? `${d.site} — ${d.url || ''}` : '진단할 사이트가 없음';
      const p = d.phase;
      if (p === 'none') { body.append(h('p', { class: 'muted' }, '주소창의 🛡️ 버튼 → "이 사이트가 이상해요"로 시작')); return; }
      if (p === 'loading' || p === 'collecting') {
        body.append(h('p', null, h('span', { class: 'spin' }), `사이트를 다시 읽으며 막은 것을 모으는 중… ${d.elapsed || 0}초`));
        body.append(h('p', { class: 'muted small' }, '이 검사 동안에만 개발자 도구 기록을 켬 — 끝나면 바로 끔'));
        return;
      }
      if (p === 'siteoff') { body.append(h('p', null, '이 사이트에서 광고 차단을 껐음. 주소창 🛡️ 버튼으로 다시 켤 수 있음')); return; }
      if (p === 'applied') {
        body.append(h('p', null, '고른 항목을 이 사이트에서만 풀고 다시 읽었음.'));
        body.append(h('div', { class: 'btns' }, btn('그래도 이상함 — 다시 검사', 'primary', () => send({ t: 'diag.rerun' })), btn('닫기', '', () => send({ t: 'diag.close' }))));
        return;
      }
      const byKey = Object.fromEntries((d.items || []).map((i) => [i.key, i]));
      const label = (it) => it ? `${kindName[it.kind] || it.kind}: ${it.value}` : '';
      if (p === 'bisect-wait') {
        body.append(h('p', null, h('span', { class: 'spin' }), `${d.round}번째 — 후보 ${d.cand.length}개 중 ${d.trial.length}개를 잠시 풀고 다시 읽는 중…`));
        return;
      }
      if (p === 'bisect') {
        body.append(h('div', { class: 'd-ask' }, '이제 사이트가 정상으로 보이나요?',
          h('div', { class: 'muted small', style: 'font-weight:400;margin-top:4px' }, `${d.round}번째 확인 · 남은 후보 ${d.cand.length}개 · 잠시 푼 것 ${d.trial.length}개`)));
        body.append(h('div', { class: 'btns' }, btn('예, 정상임', 'primary', () => send({ t: 'diag.answer', fixed: true })), btn('아니요, 그대로', '', () => send({ t: 'diag.answer', fixed: false })), btn('그만', '', () => send({ t: 'diag.close' }))));
        return;
      }
      if (p === 'found') {
        const it = byKey[d.culprit];
        body.append(h('div', { class: 'd-ask' }, '원인을 찾았음', h('div', { class: 'v', style: 'font-weight:400;margin-top:6px' }, label(it))));
        body.append(h('div', { class: 'btns' }, btn('이것만 풀기', 'primary', () => send({ t: 'diag.allow', keys: [d.culprit] })), btn('다시 검사', '', () => send({ t: 'diag.rerun' }))));
        return;
      }
      if (p === 'notfound') {
        body.append(h('p', null, '하나만 풀어서는 고쳐지지 않음 — 여러 항목이 함께 원인이거나 광고 차단과 무관한 문제일 수 있음'));
        body.append(h('div', { class: 'btns' }, btn('이 사이트 차단 끄기', 'primary', () => send({ t: 'diag.siteoff' })), btn('다시 검사', '', () => send({ t: 'diag.rerun' }))));
        return;
      }
      // done — 결과 목록
      const items = d.items || [];
      body.append(h('p', { class: 'd-sum' }, `막은 요청 ${d.blocked}개 · 검사한 항목 ${items.length}개 · 의심 높은 순`));
      if (!items.length) {
        body.append(h('p', null, '이번 검사에서는 막은 것이 없음 — 광고 차단 때문이 아닐 가능성이 큼'));
      }
      const list = h('div', { class: 'd-items' });
      const checks = [];
      for (const it of items.slice(0, 60)) {
        const can = it.kind !== 'tp';
        const cb = can ? h('input', { type: 'checkbox', 'aria-label': it.value }) : h('span', { style: 'width:17px' });
        if (can && it.score >= 5) cb.checked = true;
        if (can) checks.push([cb, it.key]);
        list.append(h('label', { class: 'd-item' }, cb, h('div', null,
          h('div', { class: 'v' }, h('span', { class: 'd-kind' + (it.score >= 5 ? ' hi' : '') }, kindName[it.kind] || it.kind), it.value, it.count ? h('span', { class: 'muted small' }, ` · ${it.count}개`) : null),
          (it.why || []).length ? h('div', { class: 'why' }, it.why.join(' · ')) : null)));
      }
      body.append(list);
      const keys = () => checks.filter(([c]) => c.checked).map(([, k]) => k);
      body.append(h('div', { class: 'btns' },
        btn('고른 것만 풀고 다시 열기', 'primary', () => { const k = keys(); if (!k.length) { toast('풀 항목을 고르세요'); return; } send({ t: 'diag.allow', keys: k }); }),
        btn('하나씩 찾기', '', () => send({ t: 'diag.bisect', keys: keys() })),
        btn('이 사이트 차단 끄기', '', () => send({ t: 'diag.siteoff' }))));
      body.append(h('p', { class: 'muted small' }, '"하나씩 찾기": 후보를 절반씩 잠시 풀어 보며 정상인지 물어 원인 하나를 찾음 (고른 것이 없으면 위에서부터 24개)'));
      if ((d.errors || []).length) {
        body.append(h('details', null, h('summary', { class: 'muted small' }, `페이지 오류 ${d.errors.length}개`),
          h('pre', { class: 'muted small', style: 'white-space:pre-wrap' }, d.errors.join('\n'))));
      }
    }
    on('diag', (m) => render(m.d));
    send({ t: 'diag.get' });
    setInterval(() => { if (last && ['loading', 'collecting', 'bisect-wait'].includes(last.phase)) send({ t: 'diag.get' }); }, 1000);
  }

  // ── 속도 비교 측정 ───────────────────────────────────
  if (page === 'speedtest') {
    let st = null;
    let filled = false;
    const box = $('sites');
    const stage = $('stage');
    const sendRect = () => {
      const r = stage.getBoundingClientRect();
      send({ t: 'st.rect', rect: { x: r.left, y: r.top, w: r.width, h: r.height }, dpr: window.devicePixelRatio || 1 });
    };
    const rectMsg = () => {
      const r = stage.getBoundingClientRect();
      return { rect: { x: r.left, y: r.top, w: r.width, h: r.height }, dpr: window.devicePixelRatio || 1 };
    };
    window.addEventListener('resize', sendRect);
    window.addEventListener('scroll', sendRect, { passive: true });
    const ms = (v) => (v == null ? '—' : v >= 1000 ? (v / 1000).toFixed(2) + '초' : Math.round(v) + 'ms');
    const val = (m) => (!m ? null : m.fail ? null : (m.lcp || m.fcp || m.load || null));
    const cell = (m) => {
      if (!m) return h('span', { class: 'muted' }, '—');
      if (m.fail) return h('span', { class: 'muted small' }, m.fail);
      return h('span', { class: 'mono' }, ms(val(m)));
    };
    const pair = (a, b) => {
      const x = val(a), y = val(b);
      const win = x != null && y != null ? (x < y ? 'f' : x > y ? 'b' : '') : '';
      return h('div', { class: 'pair' }, h('span', { class: win === 'f' ? 'win' : '' }, cell(a)), h('span', { class: 'vs' }, '/'), h('span', { class: win === 'b' ? 'win b' : '' }, cell(b)));
    };
    function render(d) {
      st = d;
      if (!filled) {
        filled = true;
        box.value = (d.defaults || []).join('\n');
      }
      const running = d.phase === 'running' || d.phase === 'creating';
      $('go').classList.toggle('hidden', running);
      $('stop').classList.toggle('hidden', !running);
      box.disabled = running;
      $('lab_f').textContent = d.phase && d.phase !== 'stopped' && d.phase !== 'error' && d.phase !== '' ? (d.shield ? '광고 차단·엔진 가속 켬' : '엔진 가속 켬 (광고 차단 꺼짐)') : '지금 설정 그대로';
      const note = $('st_note');
      note.textContent = d.note || '';
      note.classList.toggle('hidden', !d.note);
      stage.classList.toggle('on', d.phase === 'running');
      const pct = d.total ? Math.round((d.idx / d.total) * 100) : 0;
      $('bar').style.width = (d.phase === 'done' ? 100 : pct) + '%';
      const names = { f: '깃털', b: '기준' };
      const visits = { first: '첫 방문', again: '재방문' };
      $('cur').textContent = d.phase === 'creating' ? '측정용 엔진 띄우는 중…'
        : d.phase === 'running' && d.current ? `${d.idx + 1}/${d.total} · ${d.current.site} · ${names[d.current.side]} · ${visits[d.current.visit]}`
        : d.phase === 'done' ? `끝 · ${d.total}번 열어 봄` : '';
      const rows = d.rows || [];
      const any = rows.some((r) => r.f_first || r.b_first || r.f_again || r.b_again);
      $('res').classList.toggle('hidden', !any);
      if (!any) return;
      const s = d.summary || {};
      const sum = $('sum');
      sum.textContent = '';
      const pctTxt = (p) => (p == null ? '' : p > 0 ? `깃털이 ${p}% 빠름` : p < 0 ? `기준이 ${-p}% 빠름` : '같음');
      const card = (k, p) => sum.append(h('div', { class: 'stat' }, h('div', { class: 'k' }, k),
        h('div', { class: 'v' }, p && p.n ? ms(p.feather) : '—', p && p.n ? h('span', { class: 'vs' }, `기준 ${ms(p.base)}`) : null),
        h('div', { class: 'muted small' + (p && p.faster_pct > 0 ? ' ok' : '') }, p && p.n ? `${pctTxt(p.faster_pct)} · ${p.n}곳 중 ${p.wins}곳 깃털이 빠름 (중앙값)` : '')));
      card('첫 방문 · 깃털', s.first);
      card('재방문 · 깃털', s.again);
      const red = s.requests_b ? Math.round((1 - s.requests_f / s.requests_b) * 100) : null;
      sum.append(h('div', { class: 'stat' }, h('div', { class: 'k' }, '요청 수 합계 · 깃털'),
        h('div', { class: 'v' }, Number(s.requests_f || 0).toLocaleString('ko-KR'), h('span', { class: 'vs' }, `기준 ${Number(s.requests_b || 0).toLocaleString('ko-KR')}`)),
        h('div', { class: 'muted small' + (red > 0 ? ' ok' : '') }, red != null && red > 0 ? `깃털이 ${red}% 적게 요청 (광고·추적 차단)` : '')));
      const tbl = $('table');
      tbl.textContent = '';
      tbl.append(h('div', { class: 'st-row head' }, h('span', null, '사이트'), h('span', null, '첫 방문 깃털 / 기준'), h('span', null, '재방문 깃털 / 기준'), h('span', null, '요청 수 (첫 방문)')));
      for (const r of rows) {
        let host = r.site;
        try { host = new URL(r.site).host; } catch (e) { /* 그대로 */ }
        const rq = (m) => (m && !m.fail ? m.requests : '—');
        tbl.append(h('div', { class: 'st-row' }, h('span', { class: 'nm' }, host), pair(r.f_first, r.b_first), pair(r.f_again, r.b_again),
          h('span', { class: 'mono small' }, `${rq(r.f_first)} / ${rq(r.b_first)}`)));
      }
    }
    on('st', (m) => { render(m); if (m.phase === 'running') sendRect(); });
    $('go').addEventListener('click', () => {
      stage.scrollIntoView({ block: 'center' });
      setTimeout(() => send(Object.assign({ t: 'st.start', sites: box.value }, rectMsg())), 120);
    });
    $('stop').addEventListener('click', () => send({ t: 'st.stop' }));
    $('use_def').addEventListener('click', () => { if (st) box.value = (st.defaults || []).join('\n'); });
    $('use_tiles').addEventListener('click', () => {
      if (!st) return;
      if (!(st.tiles || []).length) { toast('https 바로 가기가 없음'); return; }
      box.value = st.tiles.join('\n');
    });
    send({ t: 'st.get' });
  }

  // ── 설정 ─────────────────────────────────────────────
  if (page === 'settings') {
    let cur = {};
    function apply(d) {
      cur = d.s;
      document.querySelectorAll('.seg').forEach((seg) => {
        const v = String(cur[seg.dataset.key]);
        seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === v));
      });
      $('mail_url').value = cur.mail_url || '';
      const lists = [['popup_allow', 'popup', '허용한 사이트 없음'], ['rc_sites', 'rc', '해제한 사이트 없음'], ['rc_never', 'rcnever', '없음'], ['speed_autoplay_allow', 'autoplay', '없음']];
      for (const [key, list, empty] of lists) {
        const box = $(key);
        if (!box) continue;
        box.textContent = '';
        const items = cur[key] || [];
        if (!items.length) box.append(h('span', { class: 'muted small' }, empty));
        for (const host of items) {
          box.append(h('span', { class: 'site-chip' }, host,
            h('button', { title: '빼기', 'aria-label': `${host} 빼기`, onclick: () => send({ t: 'sites.remove', list, host }) }, '×')));
        }
      }
      const apf = $('ap_field');
      if (apf) apf.classList.toggle('hidden', !cur.speed_autoplay);
      // 편의 기능
      const zb = $('zoom_sites');
      if (zb) {
        zb.textContent = '';
        const zs = Object.entries(cur.zoom_sites || {});
        if (!zs.length) zb.append(h('span', { class: 'muted small' }, '없음 — 모두 100%'));
        for (const [host, z] of zs) {
          zb.append(h('span', { class: 'site-chip' }, `${host} ${Math.round(z * 100)}%`,
            h('button', { title: '100%로', 'aria-label': `${host} 확대 비율 지우기`, onclick: () => send({ t: 'zoom.remove', host }) }, '×')));
        }
      }
      const db = $('defb');
      if (db) {
        db.textContent = d.defaultBrowser ? '설정 화면 열기' : '기본 브라우저로 설정';
        db.classList.toggle('primary', !d.defaultBrowser);
        $('defb_note').textContent = d.defaultBrowser ? '✅ 지금 기본 브라우저임 — 카카오톡·메일·한글 문서의 링크가 깃털로 열림' : '카카오톡·메일·한글 문서의 링크를 깃털로 열기 — 누르면 Windows 기본 앱 화면이 열리고, 거기서 깃털 브라우저를 고르면 됨';
      }
      const en = $('speed_engine_note');
      if (en) en.textContent = '새 사이트용 렌더러 프로세스 미리 띄우기 · 뒤로 가기 즉시 복원 · 내부 화면 스크립트 캐시 — ' + (cur.speed_engine === d.engineArgsOn ? '바꾸면 다시 시작한 뒤 적용' : '⚠️ 다시 시작하면 적용됨');
      if (d.net) net(d.net);
      $('ver').textContent = d.version;
      $('engine').textContent = d.engine || '확인 중';
      $('datadir').textContent = d.dataDir;
      const list = $('oauth-list');
      list.textContent = '';
      for (const p of d.oauth) {
        const id = h('input', { class: 'input mono', value: p.clientId, placeholder: p.idLabel });
        const sec = h('input', { class: 'input mono', type: 'password', placeholder: p.hasSecret ? '저장됨 — 바꿀 때만 입력' : p.secretLabel });
        const red = h('input', { class: 'input mono', value: p.redirect, placeholder: p.defaultRedirect });
        list.append(h('div', { class: 'card', style: 'box-shadow:none;border:1px solid var(--line);padding:16px 18px' },
          h('h2', null, `${p.label}`, h('span', { class: 'muted small' }, p.clientId ? '· 설정됨' : '· 미설정'),
            h('a', { href: p.console, style: 'margin-left:auto;font-size:13px;font-weight:600', target: '_blank' }, '개발자 콘솔 열기')),
          h('div', { class: 'field' }, h('label', null, p.idLabel), id),
          h('div', { class: 'field' }, h('label', null, p.secretLabel), sec),
          h('div', { class: 'field' }, h('label', null, '리디렉션 URI (콘솔에 등록할 값)'), red),
          h('p', { class: 'muted small', style: 'margin:4px 0 10px' }, p.hint),
          h('div', { class: 'btns' },
            h('button', { class: 'btn sm primary', onclick: () => send({ t: 'oauth.set', provider: p.id, clientId: id.value.trim(), clientSecret: sec.value.trim(), redirect: red.value.trim() }) }, '저장'),
            h('button', { class: 'btn sm', onclick: () => send({ t: 'account.login', provider: p.id }) }, '로그인 테스트'))));
      }
    }
    document.querySelectorAll('.seg').forEach((seg) => {
      seg.addEventListener('click', (e) => {
        const b = e.target.closest('button');
        if (!b) return;
        let v = b.dataset.v;
        if (seg.dataset.key === 'tab_sleep_minutes') v = Number(v);
        if (seg.dataset.key === 'tab_discard_minutes') v = Number(v);
        if (['extensions_enabled', 'memory_saver', 'popup_block', 'rc_all', 'rc_detect', 'shield_on', 'shield_youtube', 'shield_auto', 'shield_notify', 'shield_kfont', 'speed_spare', 'speed_omnibox', 'speed_engine', 'speed_preconnect', 'speed_autoplay', 'gestures', 'hello_verify', 'net_wpad_skip', 'net_tls_early', 'net_dns_auto'].includes(seg.dataset.key)) v = v === 'true';
        send({ t: 'settings.set', key: seg.dataset.key, value: v });
      });
    });
    $('save_mail').addEventListener('click', () => send({ t: 'settings.set', key: 'mail_url', value: $('mail_url').value.trim() }));
    $('open_mail').addEventListener('click', () => send({ t: 'mail.open' }));
    $('ext_manage').addEventListener('click', () => send({ t: 'open.text', text: 'feather://extensions' }));
    $('mem_open').addEventListener('click', () => send({ t: 'open.text', text: 'feather://memory' }));
    $('st_open').addEventListener('click', () => send({ t: 'open.text', text: 'feather://speedtest' }));
    $('defb').addEventListener('click', () => send({ t: 'browser.default' }));
    $('ext_restart').addEventListener('click', () => send({ t: 'ext.restart' }));
    $('clear').addEventListener('click', () => {
      if (confirm('캐시·쿠키·방문 기록을 모두 삭제할까요? 로그인된 사이트에서 로그아웃됨')) send({ t: 'data.clear' });
    });
    // 네트워크
    let netLast = null;
    const ms = (v) => (v == null ? '—' : v < 10 ? v.toFixed(1) : String(Math.round(v)));
    function net(d) {
      netLast = d;
      netlog(d.netlog);
      const pn = $('net_proxy_note');
      if (!pn) return;
      const probe = { checking: '이 네트워크에 자동 프록시 서버가 있는지 확인 중', none: '이 네트워크에는 자동 프록시 서버가 없음', found: '이 네트워크는 자동 프록시를 씀 — 건너뛰지 않음' }[d.probe] || '';
      let t;
      if (d.proxy === 'manual') t = 'Windows에 프록시 서버가 지정되어 있음 — 건너뛰지 않음';
      else if (d.proxy === 'pac') t = 'Windows에 자동 구성 스크립트가 지정되어 있음 — 건너뛰지 않음';
      else if (d.proxy === 'none') t = 'Windows 자동 검색이 꺼져 있어 엔진도 찾지 않음 — 건너뛸 것 없음';
      else if (d.skipOn) t = '✅ 지금 건너뛰는 중 (이 네트워크에는 자동 프록시 서버가 없음)';
      else if (cur.net_wpad_skip === false) t = '꺼짐 — 엔진이 매번 자동 프록시 서버를 찾음';
      else t = probe ? probe + (d.probe === 'none' ? ' — 다음 실행부터 건너뜀' : '') : '다음 실행 때 이 네트워크를 확인함';
      pn.textContent = t;
      pn.className = 'small ' + (d.skipOn ? 'ok' : 'muted');
      const tn = $('net_tls_note');
      tn.textContent = cur.net_tls_early === d.tlsOn ? '' : '⚠️ 다시 시작하면 적용됨';
      tn.className = 'small warn';
      $('net_servers').textContent = d.servers && d.servers.length ? '지금 쓰는 DNS: ' + d.servers.join(', ') : '';
      const an = $('net_auto_note');
      const a = d.auto || {};
      an.textContent = '';
      an.className = 'small muted';
      if (!a.on) an.textContent = '꺼짐';
      else if (a.managed) an.textContent = '회사·학교망(내부 DNS)으로 보여 이 네트워크에서는 점검·추천 안 함';
      else if (!a.known) an.textContent = '네트워크 확인 중';
      else if (a.dismissed) {
        an.append('이 네트워크에서는 추천 안내 그만 ', h('button', { class: 'linkbtn', onclick: () => send({ t: 'net.undismiss' }) }, '다시 받기'));
      } else if (a.rec) {
        an.className = 'small ok';
        an.textContent = a.rec.reason === 'fail'
          ? `추천: ${a.rec.label}(${a.rec.addr}) — 지금 DNS가 자주 응답하지 않음`
          : `추천: ${a.rec.label}(${a.rec.addr}) — 사이트를 처음 열 때 약 ${Math.round(a.rec.gain_ms)}ms 빨라짐 (3번 점검 결과)`;
      } else if ((a.runs || 0) < a.need) {
        an.textContent = `이 네트워크 점검 ${a.runs || 0}/${a.need}회${a.lastAt ? ' · 마지막 ' + ago(a.lastAt) : ''} — 3번 모이면 판단`;
      } else {
        an.textContent = `${a.need}번 점검 결과 지금 DNS로 충분함 · 마지막 ${ago(a.lastAt)} · 3일마다 다시 점검`;
      }
      const b = $('net_dns');
      b.disabled = !!d.dnsRunning;
      b.textContent = d.dnsRunning ? '검사 중…' : (d.dns ? '다시 검사' : '검사');
      const box = $('net_dns_result');
      box.textContent = '';
      const r = d.dns;
      if (!r || !(r.results || []).length) { box.classList.add('hidden'); return; }
      box.classList.remove('hidden');
      const val = (x) => (x.est_ms != null ? x.est_ms : null);
      const valid = r.results.filter((x) => val(x) != null && !x.failures);
      const top = valid.length ? Math.min(...valid.map(val)) : null;
      const max = Math.max(1, ...r.results.filter((x) => val(x) != null).map(val));
      const tbl = h('div', { class: 'dns-table' },
        h('div', { class: 'dns-row head' }, h('span', null, 'DNS 서버'), h('span', null, '자주 가는 사이트'), h('span', null, '처음 가는 주소'), h('span', null, '서버 연결'), h('span', null, '사이트 처음 열기 (추정)')));
      r.results.forEach((x, i) => {
        const fail = x.score == null ? (x.failures >= x.total ? '응답 없음' : '거부·응답 없음') : x.failures ? `실패 ${x.failures}/${x.total}` : '';
        const v = val(x);
        const w = v == null ? 0 : Math.max(4, Math.round((v / max) * 100));
        tbl.append(h('div', { class: 'dns-row' + (x.current ? ' cur' : '') + (i === r.best ? ' best' : '') + (v != null && v === top ? ' top' : '') },
          h('span', { class: 'nm' }, h('b', null, x.label), h('span', { class: 'muted small mono' }, x.addr)),
          h('span', { class: 'mono' }, x.cached_ms == null ? '—' : ms(x.cached_ms) + ' ms'),
          h('span', { class: 'mono' }, x.fresh_ms == null ? '—' : ms(x.fresh_ms) + ' ms'),
          h('span', { class: 'mono' }, x.connect_ms == null ? '—' : ms(x.connect_ms) + ' ms'),
          h('span', { class: 'bar' }, fail ? h('span', { class: 'muted small' }, fail)
            : v == null ? h('span', { class: 'muted small' }, '연결 못 잼') : [h('span', { class: 'track' }, h('i', { style: `width:${w}%` })), h('em', { class: 'mono' }, ms(v) + ' ms')])));
      });
      box.append(tbl);
      let msg;
      if (r.best != null) {
        const b2 = r.results[r.best];
        const curr = r.results.filter((x) => x.current && val(x) != null);
        const c = curr.length ? Math.min(...curr.map(val)) : null;
        msg = c != null ? `${b2.label}(${b2.addr})로 바꾸면 사이트를 처음 열 때 약 ${ms(c - val(b2))}ms 빨라짐 (주소 찾기 + 서버 연결) — 바꾸려면 Windows 네트워크 설정 → 연결(이더넷·Wi-Fi) → DNS 서버 할당 → 편집`
          : `지금 DNS가 응답하지 않음 — ${b2.label}(${b2.addr})로 바꾸는 것을 권장`;
      } else {
        msg = '지금 쓰는 DNS가 충분히 빠름 — 바꿀 필요 없음';
      }
      box.append(h('p', { class: 'dns-msg' + (r.best != null ? ' rec' : '') }, msg));
      box.append(h('p', { class: 'muted small' }, `${ago(r.at)} ${r.auto ? '자동 점검' : '검사'} · 처음 열기 추정 = 주소 찾기 + 그 DNS가 알려 준 서버와 오가는 시간 3번(연결·암호화·첫 요청) — 공개 DNS는 주소는 빨리 알려 줘도 먼 서버를 알려 줄 수 있어 함께 봄 · DNS는 사이트마다 처음 한 번만 영향(이후엔 엔진이 기억) · 회사·학교 내부망은 DNS를 바꾸면 내부 주소가 안 열릴 수 있음`));
      box.append(h('div', { class: 'btns' }, h('button', { class: 'btn sm', onclick: () => send({ t: 'net.open' }) }, 'Windows 네트워크 설정 열기')));
    }
    // 네트워크 기록 진단
    function netlog(n) {
      if (!n || !$('net_log_note')) return;
      const note = $('net_log_note');
      const req = $('net_log_req');
      note.className = 'small muted';
      if (n.now) { note.className = 'small ok'; note.textContent = `지금 기록 중 (${n.now}) — 다시 시작하거나 끄면 다음 실행 때 요약`; }
      else if (n.requested) { note.className = 'small warn'; note.textContent = '다음 실행에 기록함 — 다시 시작하면 시작'; }
      else note.textContent = n.busy ? '지난 기록 요약 중…' : '';
      req.textContent = n.requested ? '기록 취소' : '다음 실행에 기록';
      req.dataset.op = n.requested ? 'cancel' : 'request';
      $('net_log_restart').classList.toggle('hidden', !n.requested);
      const box = $('net_log_list');
      box.textContent = '';
      const files = n.files || [];
      box.classList.toggle('hidden', !files.length);
      const mb = (b) => (b / 1048576).toFixed(1) + 'MB';
      for (const f of files) {
        if (f.error) { box.append(h('div', { class: 'log-row' }, h('b', null, f.file || '기록'), h('span', { class: 'muted small' }, ' 읽지 못함 — ' + f.error))); continue; }
        const items = [['미리 연결', f.preconnects], ['프록시 자동 검색', f.proxy_detect], ['DNS 조회', f.dns_jobs], ['암호화 연결', f.tls_connects], ['HTTP/2', f.http2_sessions], ['HTTP/3', f.quic_sessions], ['0-RTT 흔적', f.early_data]];
        box.append(h('div', { class: 'log-row' },
          h('div', null, h('b', null, f.file), h('span', { class: 'muted small' }, ` · ${mb(f.bytes)} · ${f.seconds}초 · 이벤트 ${Number(f.events).toLocaleString('ko-KR')}개${f.complete ? '' : ' · 중간에 끊김'}`)),
          h('div', { class: 'chips' }, items.map(([k, v]) => h('span', { class: 'kv' + (v ? '' : ' zero') }, k, h('b', null, Number(v).toLocaleString('ko-KR')))))));
      }
      if (files.length) box.append(h('p', { class: 'muted small' }, '자세히 보려면 폴더의 파일을 netlog-viewer.appspot.com 에서 열면 됨 (파일은 이 PC에서만 읽힘)'));
    }
    $('net_log_req').addEventListener('click', (e) => send({ t: 'net.netlog', op: e.currentTarget.dataset.op || 'request' }));
    $('net_log_restart').addEventListener('click', () => send({ t: 'net.restart' }));
    $('net_log_open').addEventListener('click', () => send({ t: 'net.netlog', op: 'open' }));
    on('net', (m) => net(m.d));
    $('net_dns').addEventListener('click', () => send({ t: 'net.dns' }));
    // 광고 차단
    const ago = (unix) => {
      if (!unix) return '';
      const s = Math.max(0, Date.now() / 1000 - unix);
      if (s < 3600) return `${Math.max(1, Math.round(s / 60))}분 전`;
      if (s < 86400) return `${Math.round(s / 3600)}시간 전`;
      return `${Math.round(s / 86400)}일 전`;
    };
    const num = (n) => Number(n || 0).toLocaleString('ko-KR');
    function shield(d) {
      if (!d || !$('shield_lists')) return;
      for (const [key, val] of [['shield_on', d.on], ['shield_youtube', d.youtube], ['shield_auto', d.auto], ['shield_notify', d.notify], ['shield_kfont', d.kfont]]) {
        const seg = document.querySelector(`.seg[data-key="${key}"]`);
        if (seg) seg.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === String(val)));
      }
      $('shield_note').textContent = !d.engine ? '확장 기능 엔진이 꺼져 있음 — 다시 시작하면 켜짐' : (d.busy ? '⏳ ' : '') + (d.note || (d.stats ? `요청 규칙 ${num(d.stats.rules)}개 · 화면 숨김 ${num(d.stats.sites)}개 사이트 · 스크립트릿 ${num(d.stats.scriptletSites)}개 사이트` : ''));
      const box = $('shield_lists');
      box.textContent = '';
      for (const l of d.lists) {
        const cb = h('input', { type: 'checkbox', 'aria-label': l.title });
        cb.checked = l.on;
        cb.addEventListener('change', () => send({ t: 'shield.list', id: l.id, on: cb.checked }));
        const meta = [];
        if (l.rules) meta.push(`규칙 ${num(l.rules)}개`);
        if (l.updated) meta.push(`바뀜 ${ago(l.updated)}`);
        if (l.checked) meta.push(`확인 ${ago(l.checked)}`);
        if (!l.bytes && l.on) meta.push('아직 받지 않음');
        box.append(h('label', { class: 'shield-list' }, cb,
          h('span', { class: 'tag' }, l.group),
          h('span', { class: 't' }, l.title, h('div', { class: 'muted small' }, meta.join(' · '), l.error ? h('span', { class: 'err' }, ` · 오류: ${l.error}`) : null)),
          h('span', { class: 'muted small' }, l.license)));
      }
      $('shield_check').textContent = (d.lastCheck ? ` 마지막 확인 ${ago(d.lastCheck)}` : '') + (d.pending ? ` · 받아 두고 적용 안 한 목록 ${d.pending}개` : '');
      $('shield_apply').classList.toggle('hidden', !d.pending);
      const lg = $('shield_log');
      lg.textContent = '';
      if (!d.log || !d.log.length) lg.append(h('span', { class: 'muted small' }, '아직 없음 — 원본이 바뀌면 여기에 기록됨'));
      for (const c of d.log || []) lg.append(h('div', { class: 'shield-log-row' },
        h('span', { class: 'muted small' }, ago(c.at)), h('span', {}, c.title),
        h('span', { class: 'small' }, h('b', { class: 'plus' }, `+${num(c.added)}`), ' ', h('b', { class: 'minus' }, `−${num(c.removed)}`))));
      const off = $('shield_off');
      off.textContent = '';
      if (!d.off.length) off.append(h('span', { class: 'muted small' }, '없음'));
      for (const host of d.off) off.append(h('span', { class: 'site-chip' }, host, h('button', { title: '빼기', 'aria-label': `${host} 빼기`, onclick: () => send({ t: 'shield.off.remove', host }) }, '×')));
      const kf = $('shield_kfont_allow');
      kf.textContent = '';
      $('kfont_field').classList.toggle('hidden', !d.kfont);
      if (!(d.kfontAllow || []).length) kf.append(h('span', { class: 'muted small' }, '없음'));
      for (const host of d.kfontAllow || []) kf.append(h('span', { class: 'site-chip' }, host, h('button', { title: '빼기', 'aria-label': `${host} 빼기`, onclick: () => send({ t: 'shield.kfont.remove', host }) }, '×')));
      const al = $('shield_allow');
      al.textContent = '';
      const kinds = { net: '요청', css: '숨김', js: '스크립트' };
      if (!d.allow.length) al.append(h('span', { class: 'muted small' }, '없음'));
      for (const a of d.allow) al.append(h('span', { class: 'site-chip', title: a.value }, `${a.site} · ${kinds[a.kind] || a.kind} · ${a.value.length > 40 ? a.value.slice(0, 40) + '…' : a.value}`,
        h('button', { title: '되돌리기', 'aria-label': '되돌리기', onclick: () => send({ t: 'shield.allow.remove', i: a.i }) }, '×')));
      const ta = $('shield_custom');
      if (document.activeElement !== ta) ta.value = d.custom || '';
    }
    $('shield_update').addEventListener('click', () => { send({ t: 'shield.update' }); toast('필터 목록 확인 중'); });
    $('shield_apply').addEventListener('click', () => { send({ t: 'shield.apply' }); toast('받은 규칙을 적용하는 중'); });
    $('shield_custom_save').addEventListener('click', () => { send({ t: 'shield.custom', text: $('shield_custom').value }); toast('저장함 — 규칙을 다시 만드는 중'); });
    on('shield', (m) => shield(m.d));
    on('settings', (d) => { apply(d); shield(d.shield); });
    on('toast', (d) => toast(d.text));
    send({ t: 'settings.get' });
    if (location.hash) setTimeout(() => { const el = document.querySelector(location.hash); if (el) el.scrollIntoView(); }, 50);
  }
})();
