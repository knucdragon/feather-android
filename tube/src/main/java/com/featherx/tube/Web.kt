package com.featherx.tube

import android.annotation.SuppressLint
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * 홈·쇼츠·검색 결과·채널 = 유튜브 모바일 웹 (깃털 브라우저에서 빌려 온 부분)
 * - 유튜브 안 주소만 열고, 나머지 링크는 깃털 브라우저(없으면 기본 브라우저)로
 * - 유튜브 웹의 위 막대·아래 탭은 숨기고 깃털 튜브 막대·탭을 씀, 글꼴은 프리텐다드
 * - 영상을 누르면 웹 플레이어 대신 깃털 튜브 플레이어로 (이어폰 우선·오토)
 * - 광고 차단: 광고 서버 요청 막기 + 광고 칸 숨기기 + 깃털 브라우저의 유튜브 '광고 없는 재생' 스크립트(쇼츠·웹 플레이어용)
 */
@SuppressLint("SetJavaScriptEnabled")
class Web(private val a: MainActivity) {
    val view: WebView = WebView(a)
    private val scripts = ArrayList<ScriptHandler>()
    private val docStart = try { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) } catch (_: Throwable) { false }

    /** 웹 플레이어로 보기를 고른 영상 (이 영상은 깃털 튜브 플레이어로 가로채지 않음) */
    var webWatchId: String? = null

    init {
        val s = view.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.textZoom = 100
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.setBackgroundColor(Ui.bg)
        view.isVerticalScrollBarEnabled = false
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.addJavascriptInterface(Bridge(), "TubeBridge")
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        install()
    }

    /** 페이지 시작 스크립트 (설정이 바뀌면 다시) */
    fun install() {
        scripts.forEach { try { it.remove() } catch (_: Throwable) {} }
        scripts.clear()
        if (!docStart) return
        if (Prefs.adBlock) mweb()?.let { add(it) }
        add(tubeJs())
    }

    @SuppressLint("RequiresFeature")
    private fun add(js: String) {
        try {
            scripts.add(WebViewCompat.addDocumentStartJavaScript(view, js, ORIGINS))
        } catch (_: Throwable) {
        }
    }

    fun load(url: String) = view.loadUrl(url)
    fun url(): String = view.url ?: ""

    fun pauseMedia() {
        view.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){try{m.pause()}catch(e){}})", null)
    }

    fun destroy() {
        try {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        } catch (_: Throwable) {
        }
    }

    private var mwebJs: String? = null
    private fun mweb(): String? = mwebJs ?: try {
        a.assets.open("yt/mweb.js").use { String(it.readBytes(), Charsets.UTF_8) }
            .replace(Regex("^/\\*[\\s\\S]*?\\*/\\s*"), "").trim().also { mwebJs = it }
    } catch (_: Exception) {
        null
    }

    private fun css(): String {
        val sb = StringBuilder()
        // 프리텐다드 (앱 안 글꼴을 같은 사이트 주소로 건넴)
        sb.append("@font-face{font-family:'TubeP';src:url('/__tube/f/r') format('truetype');font-weight:100 500;font-display:swap}")
        sb.append("@font-face{font-family:'TubeP';src:url('/__tube/f/b') format('truetype');font-weight:600 900;font-display:swap}")
        sb.append("html,body,ytm-app,button,input,textarea,span,div,a,h1,h2,h3,h4,p,yt-formatted-string{font-family:'TubeP',Roboto,'Noto Sans KR',sans-serif!important}")
        // 유튜브 웹의 위 막대·아래 탭 → 깃털 튜브 막대·탭
        sb.append("#header-bar,ytm-mobile-topbar-renderer,.mobile-topbar-header,ytm-pivot-bar-renderer{display:none!important}")
        sb.append(".page-container,ytm-app,#app{padding-top:0!important;margin-top:0!important}ytm-app{padding-bottom:0!important}")
        sb.append("ytm-feed-filter-chip-bar-renderer,.chip-bar{top:0!important}")
        if (Prefs.adBlock) {
            sb.append(
                listOf(
                    "ytm-promoted-sparkles-web-renderer", "ytm-promoted-video-renderer", "ytm-companion-ad-renderer", "ad-slot-renderer",
                    "ytm-ad-slot-renderer", "ytm-rich-item-renderer:has(ad-slot-renderer)", "ytm-rich-item-renderer:has(ytm-ad-slot-renderer)",
                    "ytm-item-section-renderer:has(ad-slot-renderer)", "ytm-statement-banner-renderer", "ytm-mealbar-promo-renderer",
                    ".mealbar-promo-renderer", "ytm-paid-content-overlay-renderer", "ytm-brand-video-singleton-renderer",
                    "ytm-brand-video-shelf-renderer", "ytm-promoted-sparkles-text-search-renderer", "ytm-companion-slot",
                ).joinToString(",") + "{display:none!important}",
            )
        }
        return sb.toString()
    }

    private fun tubeJs(): String = "(function(){if(window.__tube)return;try{Object.defineProperty(window,'__tube',{value:1});}catch(e){}" +
        "var css=" + JSONObject.quote(css()) + ";" +
        "function st(){if(document.getElementById('tube-css'))return;var s=document.createElement('style');s.id='tube-css';s.textContent=css;(document.head||document.documentElement).appendChild(s);}" +
        "if(document.documentElement)st();document.addEventListener('DOMContentLoaded',st);" +
        // 영상 링크 → 깃털 튜브 플레이어
        "function vid(h){try{var u=new URL(h,location.href);if(!/(^|\\.)youtube\\.com$/.test(u.hostname))return null;" +
        "if(u.pathname==='/watch')return[u.searchParams.get('v'),parseInt(u.searchParams.get('t')||'0',10)||0];" +
        "var m=/^\\/live\\/([\\w-]{11})/.exec(u.pathname);if(m)return[m[1],0];}catch(e){}return null;}" +
        "window.addEventListener('click',function(e){var B=window.TubeBridge;if(!B||!B.useNative())return;" +
        "var a=e.target&&e.target.closest&&e.target.closest('a[href]');if(!a)return;var r=vid(a.href);if(!r||!r[0]||r[0].length!==11)return;" +
        "e.preventDefault();e.stopImmediatePropagation();B.open(r[0],r[1]);},true);" +
        // 유튜브 웹의 [구독] 버튼(로그인 필요) → 깃털 튜브 구독(로그인 없이 이 폰에)
        "function chan(el){var p=location.pathname,m=/^\\/(@[^\\/]+|channel\\/[^\\/]+|c\\/[^\\/]+|user\\/[^\\/]+)/.exec(p);" +
        "if(m){var mt=document.querySelector('meta[property=\"og:title\"]');var t=(mt&&mt.content)||document.title.replace(/ - YouTube$/,'');return[location.origin+'/'+m[1],t];}" +
        "var n=el;for(var i=0;i<12&&n;i++){n=n.parentElement;if(!n)break;var a=n.querySelector('a[href^=\"/@\"],a[href^=\"/channel/\"],a[href*=\"youtube.com/@\"],a[href*=\"youtube.com/channel/\"]');" +
        "if(a)return[a.href,(a.textContent||a.getAttribute('aria-label')||'').trim()];}return null;}" +
        "window.addEventListener('click',function(e){var B=window.TubeBridge;if(!B)return;var s=e.target&&e.target.closest&&e.target.closest(" +
        "'ytm-subscribe-button-renderer,yt-subscribe-button-view-model,ytm-subscribe-button-view-model,.ytSubscribeButtonViewModelHost,.subscribe-button,button[aria-label*=\"구독\"],button[aria-label^=\"Subscribe\"],button[aria-label^=\"subscribe\"]');" +
        "if(!s||s.closest('ytm-pivot-bar-renderer'))return;e.preventDefault();e.stopImmediatePropagation();var c=chan(s);B.subscribe(c?c[0]:'',c?c[1]:'');},true);" +
        // 웹 안 이동 알림 (아래 탭 표시·놓친 영상 가로채기)
        "function nav(){try{window.TubeBridge&&TubeBridge.nav(location.href);}catch(e){}}" +
        "['pushState','replaceState'].forEach(function(k){var o=history[k];if(typeof o!=='function')return;" +
        "history[k]=function(){var r=o.apply(this,arguments);setTimeout(nav,0);return r;};});" +
        "window.addEventListener('popstate',nav);})();"

    inner class Bridge {
        @JavascriptInterface
        fun useNative(): Boolean = Prefs.nativePlayer

        @JavascriptInterface
        fun open(id: String, t: Int) {
            if (Yt.idOf(id) != id) return
            a.runOnUiThread { a.openVideo(id, t * 1000L, null) }
        }

        @JavascriptInterface
        fun subscribe(url: String, name: String) {
            a.runOnUiThread {
                if (url.isEmpty()) a.snack("채널을 찾지 못했어요. 영상 화면의 [구독]을 눌러 주세요", "🤔")
                else a.subscribeChannel(url, name)
            }
        }

        @JavascriptInterface
        fun nav(url: String) {
            a.runOnUiThread { a.onWebNav(url) }
        }
    }

    private fun isYt(h: String) = h == "youtube.com" || h.endsWith(".youtube.com") || h == "youtube-nocookie.com" || h.endsWith(".youtube-nocookie.com")

    /** /watch?v=… 또는 /live/… 의 영상 ID */
    fun watchId(u: Uri): String? {
        val h = u.host ?: return null
        if (!isYt(h)) return null
        val p = u.path ?: return null
        if (p == "/watch") return u.getQueryParameter("v")?.takeIf { it.length == 11 }
        if (p.startsWith("/live/")) return p.removePrefix("/live/").take(11).takeIf { it.length == 11 }
        return null
    }

    inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            val scheme = u.scheme ?: ""
            val host = u.host ?: ""
            if (scheme == "vnd.youtube" || scheme == "intent") {
                Yt.idOf(u.toString())?.let { a.openVideo(it, 0, null) }
                return true
            }
            if (scheme != "http" && scheme != "https") return true
            if (host == "youtu.be") {
                Yt.idOf(u.toString())?.let { a.openVideo(it, 0, null) }
                return true
            }
            if (isYt(host)) {
                // 설명란 링크 (youtube.com/redirect?q=…) → 밖으로
                if (u.path == "/redirect") {
                    u.getQueryParameter("q")?.let { a.openExternal(Uri.parse(it)) }
                    return true
                }
                val id = watchId(u)
                if (id != null && Prefs.nativePlayer && id != webWatchId && request.isForMainFrame) {
                    a.openVideo(id, (u.getQueryParameter("t")?.filter { it.isDigit() }?.toLongOrNull() ?: 0L) * 1000, null)
                    return true
                }
                return false
            }
            if (host.endsWith("google.com") || host.endsWith("gstatic.com") || host.endsWith("googleusercontent.com")) return false
            if (!request.isForMainFrame) return false
            a.openExternal(u)
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val u = request.url
            val host = u.host ?: return null
            val path = u.path ?: ""
            if (path.startsWith("/__tube/f/") && isYt(host)) return font(path.endsWith("/b"))
            if (!Prefs.adBlock) return null
            if (BLOCK_HOSTS.any { host == it || host.endsWith(".$it") }) return empty()
            if (isYt(host) && BLOCK_PATHS.any { path.startsWith(it) }) return empty()
            return null
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            url?.let { a.onWebNav(it) }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            a.recreateWeb()
            return true
        }
    }

    private fun font(bold: Boolean): WebResourceResponse? = try {
        val s = a.resources.openRawResource(if (bold) R.font.pretendard_semibold else R.font.pretendard_regular)
        WebResourceResponse("font/ttf", null, 200, "OK", mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=31536000"), s)
    } catch (_: Throwable) {
        null
    }

    private fun empty() = WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    inner class Chrome : WebChromeClient() {
        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view != null) a.showCustom(view, callback) else callback?.onCustomViewHidden()
        }

        override fun onHideCustomView() {
            a.hideCustom()
        }
    }

    companion object {
        const val HOME = "https://m.youtube.com/"
        const val SHORTS = "https://m.youtube.com/shorts/"
        private val ORIGINS = setOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
        private val BLOCK_HOSTS = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
            "googletagservices.com", "googletagmanager.com", "imasdk.googleapis.com", "adservice.google.com",
        )
        private val BLOCK_PATHS = listOf("/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info", "/youtubei/v1/log_event")
    }
}
