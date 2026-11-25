package com.featherx.browser

import org.json.JSONObject

/**
 * 웹 페이지가 시작될 때 넣는 작은 스크립트들 (androidx.webkit 문서 시작 스크립트)
 * - 주요 사이트 광고 차단 우회 막기(스크립트릿) · 유튜브 쇼츠·추천 숨김
 * - GPC(추적하지 마세요) · AMP 대신 원래 페이지 · 누르는 순간 미리 불러오기 · 확대 허용 · 뒤에서 재생
 * - 쿠키 동의창 감지기 · 구글 로그인 팝업(One Tap) 숨김
 * 페이지의 값을 바꿔야 하는 것(GPC·뒤에서 재생·스크립트릿)은 페이지 공간에, 나머지는 깃털 공간(t.world)에
 */
object Inject {
    private val YT = setOf("https://youtube.com", "https://*.youtube.com", "https://youtube-nocookie.com", "https://*.youtube-nocookie.com")
    private val ALL = setOf("*")

    /** 탭 하나에 넣을 스크립트를 모두 다시 걺 (설정이 바뀌면 다음 페이지부터) */
    fun apply(a: MainActivity, t: Tab) {
        val v = t.view ?: return
        t.scripts.forEach { try { it.remove() } catch (_: Throwable) {} }
        t.scripts.clear()
        val p = a.prefs
        fun add(js: String, origins: Set<String>) { Wk.addScript(v, js, origins)?.let { t.scripts.add(it) } }
        fun iso(js: String, origins: Set<String>) { Wk.addScriptIn(v, js, origins, t.world)?.let { t.scripts.add(it) } }
        if (p.shield) a.shield?.script?.let { add(offGuard(p.shieldOff) + it, ShieldBuild.scriptOrigins()) }
        val yt = ytCss(p.ytShorts, p.ytRelated)
        if (yt.isNotEmpty()) iso(style("fb-yt", yt), YT)
        if (p.shield && p.oneTap) iso(style("fb-onetap", ONE_TAP_CSS), ALL)
        if (p.shield && p.cookieAuto) Consent.detector.takeIf { it.isNotEmpty() }?.let { iso(it, ALL) }
        if (p.gpc) add(GPC, ALL)
        if (p.linkClean) iso(DEAMP, ALL)
        if (p.prefetch) iso(PREFETCH, ALL)
        if (p.forceZoom) iso(ZOOM, ALL)
        if (p.bgPlay) add(BG_PLAY, ALL)
    }

    /** 구글 로그인 팝업(One Tap) — 구글이 아닌 사이트에서 저절로 뜨는 창 (로그인 버튼은 그대로) */
    private const val ONE_TAP_CSS = "#credential_picker_container,#credential_picker_iframe,iframe[src*=\"accounts.google.com/gsi/iframe/select\"]{display:none!important}"

    /** 방패를 끈 사이트에서는 스크립트릿을 돌리지 않음 */
    private fun offGuard(off: Set<String>): String {
        if (off.isEmpty()) return ""
        val list = off.joinToString(",") { JSONObject.quote(it) }
        return "if(![$list].some(function(o){var h=location.hostname;return h===o||h.slice(-o.length-1)==='.'+o;}))"
    }

    fun ytCss(shorts: Boolean, related: Boolean): String {
        val sels = ArrayList<String>()
        if (shorts) sels += listOf(
            "ytm-reel-shelf-renderer", "ytm-shorts-lockup-view-model", "ytm-shorts-lockup-view-model-v2",
            "ytm-pivot-bar-item-renderer:has(.pivot-shorts)", "ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model)",
            "grid-shelf-view-model:has(ytm-shorts-lockup-view-model)", "ytm-video-with-context-renderer:has(a[href^=\"/shorts/\"])",
            "ytd-reel-shelf-renderer", "ytd-rich-shelf-renderer[is-shorts]", "ytd-rich-section-renderer:has(ytm-shorts-lockup-view-model)",
            "ytd-guide-entry-renderer:has(a[title=\"Shorts\"])", "ytd-mini-guide-entry-renderer[aria-label=\"Shorts\"]",
            "ytd-video-renderer:has(a[href^=\"/shorts/\"])", "yt-tab-shape[tab-title=\"Shorts\"]",
        )
        if (related) sels += listOf(
            "ytm-item-section-renderer[section-identifier=\"related-items\"]", "ytm-single-column-watch-next-results-renderer ytm-item-section-renderer + ytm-item-section-renderer",
            "ytm-browse ytm-rich-grid-renderer", "#related", "ytd-watch-next-secondary-results-renderer",
            "ytd-browse[page-subtype=\"home\"] ytd-rich-grid-renderer", ".ytp-endscreen-content", ".ytp-ce-element",
        )
        return if (sels.isEmpty()) "" else sels.joinToString(",") + "{display:none!important}"
    }

    fun style(id: String, css: String) =
        "(function(){var c=" + JSONObject.quote(css) + ";function a(){if(document.getElementById('" + id + "'))return;var s=document.createElement('style');s.id='" + id +
            "';s.textContent=c;(document.head||document.documentElement).appendChild(s);}if(document.documentElement)a();document.addEventListener('DOMContentLoaded',a);})();"

    /** 사이트에 '추적하지 마세요' 알림 (navigator.globalPrivacyControl) */
    private const val GPC =
        "(function(){try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true,enumerable:true});}catch(e){}})();"

    /** 구글 AMP 페이지면 원래(canonical) 페이지로 — 같은 곳을 두 번 오가지 않게 기억 */
    private const val DEAMP = "(function(){if(window.top!==window)return;var h=document.documentElement;if(!h||!(h.hasAttribute('amp')||h.hasAttribute('\u26a1')))return;" +
        "function go(){var l=document.querySelector('link[rel=\"canonical\"]');if(!l)return false;var u=l.href;if(!/^https?:/.test(u)||u.split('#')[0]===location.href.split('#')[0])return true;" +
        "try{var k='fbAmp:'+u;if(sessionStorage.getItem(k))return true;sessionStorage.setItem(k,'1');}catch(e){}location.replace(u);return true;}" +
        "if(go())return;var mo=new MutationObserver(function(){if(go())mo.disconnect();});mo.observe(h,{childList:true,subtree:true});" +
        "document.addEventListener('DOMContentLoaded',function(){mo.disconnect();go();});})();"

    /**
     * 링크를 누르는 순간(손가락이 움직이지 않고 70ms) 미리 불러오기 — 같은 사이트는 prefetch, 다른 사이트는 미리 연결
     * 스크롤하려고 닿은 손가락은 취소. 로그아웃 같은 주소는 건너뜀
     */
    private const val PREFETCH = "(function(){if(window.top!==window)return;var done={},n=0,tm=0,x0=0,y0=0;" +
        "function cancel(){if(tm){clearTimeout(tm);tm=0;}}" +
        "document.addEventListener('pointerdown',function(e){cancel();var a=e.target&&e.target.closest&&e.target.closest('a[href]');if(!a||a.hasAttribute('download'))return;" +
        "var u;try{u=new URL(a.href,location.href);}catch(x){return;}if(u.protocol!=='https:'&&u.protocol!=='http:')return;u.hash='';var s=u.href;" +
        "if(s===location.href.split('#')[0]||done[s]||n>15||/log-?out|sign-?out|delete|remove|unsubscribe/i.test(s))return;x0=e.clientX;y0=e.clientY;" +
        "tm=setTimeout(function(){tm=0;done[s]=1;n++;var l=document.createElement('link');if(u.origin===location.origin){l.rel='prefetch';l.href=s;}else{l.rel='preconnect';l.href=u.origin;}" +
        "(document.head||document.documentElement).appendChild(l);},70);},{capture:true,passive:true});" +
        "document.addEventListener('pointermove',function(e){if(tm&&(Math.abs(e.clientX-x0)>8||Math.abs(e.clientY-y0)>8))cancel();},{capture:true,passive:true});" +
        "document.addEventListener('pointercancel',cancel,true);document.addEventListener('scroll',cancel,{capture:true,passive:true});})();"

    /** 확대를 막은 사이트도 두 손가락으로 확대 */
    private const val ZOOM = "(function(){if(window.top!==window)return;function fix(){var ms=document.querySelectorAll('meta[name=viewport]');for(var i=0;i<ms.length;i++){var m=ms[i];" +
        "var c=m.getAttribute('content')||'';var n=c.replace(/(user-scalable|maximum-scale|minimum-scale)\\s*=\\s*[^,;]*/gi,'').replace(/[,;]\\s*(?=[,;])/g,'').replace(/^[\\s,;]+|[\\s,;]+$/g,'');" +
        "var v=(n?n+', ':'')+'user-scalable=yes, maximum-scale=10';if(v!==c)m.setAttribute('content',v);}}" +
        "var mo=new MutationObserver(fix);mo.observe(document.documentElement,{childList:true,subtree:true});" +
        "document.addEventListener('DOMContentLoaded',function(){fix();mo.disconnect();});})();"

    /** 앱을 내려도 영상·소리가 멈추지 않게 — 화면이 보이는 것처럼 알리고, 재생 상태를 앱에 전함 */
    private const val BG_PLAY = "(function(){try{Object.defineProperty(Document.prototype,'hidden',{get:function(){return false},configurable:true});" +
        "Object.defineProperty(Document.prototype,'visibilityState',{get:function(){return 'visible'},configurable:true});" +
        "var stop=function(e){e.stopImmediatePropagation();};window.addEventListener('visibilitychange',stop,true);document.addEventListener('visibilitychange',stop,true);" +
        "document.addEventListener('webkitvisibilitychange',stop,true);}catch(e){}" +
        "var t=0;function send(){clearTimeout(t);t=setTimeout(function(){var ms=document.querySelectorAll('video,audio'),p=false;for(var i=0;i<ms.length;i++){var m=ms[i];if(!m.paused&&!m.ended)p=true;}" +
        "try{if(window.fbMedia)fbMedia.postMessage(p?'1':'0');}catch(e){}},150);}" +
        "['play','playing','pause','ended','emptied'].forEach(function(n){document.addEventListener(n,send,true);});})();"
}
