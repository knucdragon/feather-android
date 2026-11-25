// 깃털 안드로이드 — PC 깃털 화면(pages.js)이 쓰는 window.chrome.webview를 앱과 잇는 다리
// 앱이 이 페이지(https://feather.internal)에만 메시지 통로(MessagePort)를 넘겨줌 → 다른 사이트는 쓸 수 없음
'use strict';
(() => {
  let port = null;
  const queue = [];
  const listeners = [];
  window.addEventListener('message', (e) => {
    if (port || e.data !== 'feather:port' || !e.ports || !e.ports[0]) return;
    port = e.ports[0];
    port.onmessage = (m) => {
      let d;
      try { d = JSON.parse(m.data); } catch (_) { return; }
      listeners.forEach((f) => f({ data: d }));
    };
    queue.splice(0).forEach((s) => port.postMessage(s));
  });
  window.chrome = window.chrome || {};
  window.chrome.webview = {
    postMessage(m) { const s = JSON.stringify(m); if (port) port.postMessage(s); else queue.push(s); },
    addEventListener(type, f) { if (type === 'message') listeners.push(f); },
  };
})();
