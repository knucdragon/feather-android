/* 깃털: 쿠키 동의창 감지기 — 보이면 앱에 알려 autoconsent 본체를 그때만 넣음 (주 프레임만) */
(function(){if(window.top!==window||window.__fbAcDet)return;window.__fbAcDet=1;var B=window.fbAc;if(!B)return;
var S=/*SELECTORS*/[],q=null,sent=0;
// 선택자 검사: 끝이 덜 닫힌 선택자(예: a[href="x")는 혼자서는 통과하므로 뒤에 표지를 붙여 확인
function build(){var Z=',#fb-z',ok=[];for(var i=0;i<S.length;i+=40){var c=S.slice(i,i+40),j=c.join(',');try{document.querySelector(j+Z);ok.push(j);}catch(e){for(var k=0;k<c.length;k++){try{document.querySelector(c[k]+Z);ok.push(c[k]);}catch(x){}}}}q=ok.join(',');}
function check(){if(sent||window.__fbAcOn)return;try{if(q===null)build();if(q&&document.querySelector(q)){sent=1;B.postMessage('cmp');}}catch(e){}}
function start(){try{B.postMessage('dcl '+location.href);}catch(e){}check();[700,2000,4500].forEach(function(t){setTimeout(check,t);});}
if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',start);else start();})();
