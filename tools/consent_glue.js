/* 깃털 연결부: 앱(fbAc)과 메시지 주고받기 */
var B=window.fbAc;if(!B)return;
var ac=new AutoConsent(function(m){if(m&&m.type==='report')return;try{B.postMessage(JSON.stringify(m));}catch(e){}},null,null);
B.addEventListener('message',function(e){var m;try{m=JSON.parse(e.data);}catch(x){return;}if(m&&m.type)ac.receiveMessageCallback(m);});
