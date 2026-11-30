package com.featherx.browser

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.SystemClock
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebMessage
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** 탭 하나의 페이지 불러오기 처리 — 방패(차단), 내부 화면, 구글 로그인, 다른 앱 열기 */
class WebClient(private val a: MainActivity, private val t: Tab) : WebViewClient() {

    /** 요청 가로채기 (다른 스레드) — 판정은 해시 표 이진 탐색이라 수 마이크로초 */
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val u = request.url
        val host = u.host?.lowercase() ?: return null
        if (host == Urls.INTERNAL_HOST) {
            // 내부 화면은 깃털이 직접 연 탭에서만 (다른 사이트가 틀(iframe)로 끼워 넣지 못하게)
            return if (request.isForMainFrame || t.internal) a.pages.serve(u) else BLOCKED
        }
        if (request.isForMainFrame) {
            // 위험 사이트: 링크·주소 입력에서 못 거른 경우(뒤로 가기·복원 등) — 빈 페이지로 막고 경고 화면으로
            if (a.prefs.badSites && host !in t.badOk && a.shield?.dangerous(host) == true) {
                val url = u.toString()
                a.ui.post { if (t.view === view) view.loadUrl(Urls.warnUrl(url)) }
                return BLOCKED
            }
            return null
        }
        if (!t.shieldOn) return null
        val s = a.shield ?: return null
        // 구글 로그인 팝업(One Tap) — 구글이 아닌 사이트에서 저절로 뜨는 창만
        if (host == "accounts.google.com" && a.prefs.oneTap && u.path?.startsWith("/gsi/iframe/select") == true) {
            val ph = t.pageHost
            if (ph != null && !Urls.site(ph).startsWith("google.") && !ph.endsWith("youtube.com")) {
                t.blocked.incrementAndGet()
                return BLOCKED
            }
        }
        if (s.shouldBlock(host, t.pageHost, a.shieldOpts, u.toString())) {
            t.blocked.incrementAndGet()
            return BLOCKED
        }
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (!request.isForMainFrame) {
            // 틀 안의 앱 실행 주소는 사용자가 누른 경우만
            return if (Urls.isHttp(url) || url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")) false
            else External.openScheme(a, url, request.hasGesture()) { }
        }
        if (Urls.isInternal(url)) return !t.internal // 다른 사이트가 내부 화면으로 보내는 것은 막음
        if (!Urls.isHttp(url)) return External.openScheme(a, url, request.hasGesture() || request.isRedirect, ask = !request.hasGesture()) { fb -> view.loadUrl(fb) }
        val host = Urls.hostOf(url) ?: return false
        // 피싱·악성 사이트 → 경고 화면 (위험한 주소는 기록에 남기지 않음)
        if (a.dangerous(t, url)) {
            view.loadUrl(Urls.warnUrl(url))
            return true
        }
        // 원치 않는 페이지 막기: 뒤로·앞으로 간 직후 사용자가 누르지 않은 다른 사이트로 보내면 막음
        if (SystemClock.uptimeMillis() < t.guardUntil && !request.hasGesture() && !request.isRedirect) {
            val here = Urls.hostOf(t.url)
            if (here != null && Urls.site(here) != Urls.site(host)) {
                t.guardUntil = 0
                a.toast("뒤로 가기를 막는 페이지 이동을 건너뜀")
                return true
            }
        }
        val get = request.method.equals("GET", ignoreCase = true)
        // 추적 꼬리표·바운스·AMP 정리
        if (get && a.prefs.linkClean) {
            val c = LinkClean.clean(url)
            if (c != url) { view.loadUrl(a.upgrade(t, c)); return true }
        }
        // HTTPS로 올리기 (사이트가 http로 되돌려 보내면 http를 허용하고 기억)
        if (get && url.startsWith("http://")) {
            if (request.isRedirect && t.upgradedHost == host && SystemClock.uptimeMillis() - t.upgradedAt < 10_000) {
                a.prefs.httpOk = a.prefs.httpOk + host
                t.upgradedHost = null
            } else {
                val up = a.upgrade(t, url)
                if (up != url) { view.loadUrl(up); return true }
            }
        }
        if (GoogleRoute.classify(url) == GoogleNav.SERVICE && a.routeGoogle(t, url)) return true
        trackGoogle(url)
        a.siteSettings(t, url)
        return false
    }

    /** 구글 계정 화면에 들어서면 어디서 왔는지 기억 (막히면 크롬 화면에서 이어서 열려고) */
    private fun trackGoogle(url: String) {
        val kind = GoogleRoute.classify(url)
        val host = Urls.hostOf(url) ?: ""
        if (kind != GoogleNav.NONE) {
            if (t.googleUrl == null) {
                t.googleUrl = url
                t.googleKind = kind
                t.googleFrom = t.url
                t.googleWarned = false
            }
        } else if (host != "google.com" && !host.endsWith(".google.com")) {
            t.googleUrl = null
            t.googleKind = GoogleNav.NONE
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        // 앞 페이지에서 막은 수는 누적에 더하고 새로 셈
        val n = t.blocked.getAndSet(0)
        a.prefs.addBlocked(n.toLong())
        val internal = Urls.isInternal(url)
        if (Urls.hostOf(url) != Urls.hostOf(t.url)) t.icon = null
        // 새 문서마다 통로를 새로 (다시 불러오기 포함)
        a.closePort(t)
        trackGoogle(url) // t.url이 바뀌기 전에 — 어디서 왔는지 기억
        t.internal = internal
        t.url = url
        t.loading = true
        t.progress = 10
        t.consentDone = false
        val host = if (internal) null else Urls.hostOf(url)
        t.pageHost = host
        if (t === a.active) Crash.host = if (t.secret) null else host
        // 저장본(앱 안 파일)을 연 탭만 잠깐 파일 열기를 허용 — 다른 페이지로 가면 바로 닫음
        if (view.settings.allowContentAccess && !Offline.isOffline(a, url)) view.settings.allowContentAccess = false
        if (a.saverOn) a.applySaverTo(t, view)
        val s = a.shield
        t.shieldOn = !internal && a.prefs.shield && host != null && host !in a.prefs.shieldOff && (s == null || !s.pageAllowed(host))
        if (!internal && t.rate != 1f) t.rate = 1f
        if (GoogleRoute.isBlockedPage(url)) a.ui.post { a.googleBlocked(t) }
        if (t === a.active) {
            a.updateUi()
        }
    }

    /** 새 화면이 그려지기 직전 — 광고 자리 숨김 CSS를 넣음 */
    override fun onPageCommitVisible(view: WebView, url: String) {
        val host = t.pageHost ?: return
        val mine = a.hidden[Urls.site(host)] ?: emptyList()
        val css = (if (t.shieldOn) a.shield?.css(host, a.shieldOpts, mine) else null)
            ?: mine.takeIf { it.isNotEmpty() }?.joinToString("") { "$it{display:none!important}\n" }
        if (css != null) {
            view.evaluateJavascript(
                "(function(){if(document.getElementById('fb-shield'))return;var s=document.createElement('style');s.id='fb-shield';s.textContent=" +
                    JSONObject.quote(css) + ";(document.head||document.documentElement).appendChild(s);})()",
                null,
            )
        }
        // 확장 숨김 (글자·계산된 스타일로 찾는 규칙) — 규칙이 있는 사이트에서만
        if (t.shieldOn) {
            val rules = a.shield?.procRules(host, a.shieldOpts)
            if (!rules.isNullOrEmpty()) Proc.script(a, rules)?.let { view.evaluateJavascript(it, null) }
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        t.loading = false
        t.progress = 100
        if (Urls.isInternal(url)) connectPort(view)
        else if (Urls.hostOf(url) == "accounts.google.com" && !t.googleWarned) {
            view.evaluateJavascript(GoogleRoute.BLOCKED_TEXT_JS) { r -> if (r == "true") a.googleBlocked(t) }
        }
        if (t === a.active) a.updateUi()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        t.url = url
        if (!isReload && !t.secret && HistoryDb.recordable(url)) {
            val typed = t.typedNext
            t.typedNext = false
            val title = view.title ?: ""
            a.io.execute { try { a.history.visit(url, if (title.startsWith("http")) "" else title, typed) } catch (_: Exception) {} }
        }
        if (GoogleRoute.isBlockedPage(url)) a.googleBlocked(t)
        if (t === a.active) {
            a.updateUrlBar()
            a.updateNav()
        }
    }

    /** 내부 화면에만 메시지 통로를 넘김 (보내는 곳을 https://feather.internal로 못 박음) */
    private fun connectPort(view: WebView) {
        if (t.port != null) return
        val ports = view.createWebMessageChannel()
        val mine = ports[0]
        t.port = mine
        mine.setWebMessageCallback(object : android.webkit.WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: android.webkit.WebMessagePort, message: WebMessage) {
                val d = message.data ?: return
                a.ui.post { if (t.port === mine) PageHost.onMessage(a, t, d) }
            }
        })
        view.postWebMessage(WebMessage("feather:port", arrayOf(ports[1])), Uri.parse(Urls.INTERNAL))
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame && request.url.host == "accounts.google.com" && errorResponse.statusCode in intArrayOf(401, 403)) {
            a.googleBlocked(t)
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame && a.httpsFailed(t, request.url.toString())) return
        if (request.isForMainFrame) {
            t.loading = false
            if (t === a.active) a.updateUi()
        }
    }

    /** 인증서 문제는 열지 않음 (넘어가기 없음 — 개인정보 보호) */
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        if (a.httpsFailed(t, error.url)) return
        if (error.url == view.url || error.url == t.url) a.toast("보안 인증서 문제로 이 사이트를 열지 않음")
    }

    /** 웹 엔진이 멈추면 그 탭만 다시 불러옴 (앱 전체가 꺼지지 않게) */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (t.view === view) {
            a.closePort(t)
            // 뒤로 가기 기록은 앱 쪽에 있어 렌더러가 죽어도 저장됨 → 깨어날 때 그 자리부터 (뒤 탭도)
            t.state = Wk.saveState(view)
            t.hangDialog?.dismiss()
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            t.view = null
            if (t === a.active) {
                a.toast("페이지가 멈춰 다시 불러옴")
                a.active = null
                a.activate(t)
            }
        }
        view.destroy()
        return true
    }

    companion object {
        private val BLOCKED: WebResourceResponse
            get() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))
    }
}
