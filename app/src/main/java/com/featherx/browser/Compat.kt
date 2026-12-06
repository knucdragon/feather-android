package com.featherx.browser

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.CustomHeader
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptExecutionWorld
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.PrefetchException
import androidx.webkit.PrerenderException
import androidx.webkit.PrerenderOperationCallback
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException

/**
 * androidx.webkit 기능 모음 — 폰의 웹 엔진(WebView)이 지원할 때만 씀 (오래된 엔진이면 조용히 건너뜀)
 * 뒤로 가기 캐시·문서 시작 스크립트·비밀 탭용 프로필·미리 연결·요청 헤더
 * 따로 떨어진 실행 공간(isolated world)·첫 화면 시간·웹 엔진 미리 띄우기·미리 받기
 */
object Wk {
    private fun has(f: String) = try { WebViewFeature.isFeatureSupported(f) } catch (_: Throwable) { false }

    val docStart by lazy { has(WebViewFeature.DOCUMENT_START_SCRIPT) }
    val listener by lazy { has(WebViewFeature.WEB_MESSAGE_LISTENER) }
    val profiles by lazy { has(WebViewFeature.MULTI_PROFILE) }
    val headers by lazy { has(WebViewFeature.CUSTOM_REQUEST_HEADERS) }
    /** 페이지 스크립트와 따로 떨어진 실행 공간 — 페이지가 깃털 스크립트를 보거나 건드리지 못함 */
    val worlds by lazy { has(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD) }

    /** 웹 엔진을 화면을 멈추지 않고 미리 띄움 (첫 탭을 만들기 전) — 끝나면 done (실패해도) */
    fun startUp(ctx: android.content.Context, done: () -> Unit) {
        var called = false
        val once = { if (!called) { called = true; done() } }
        try {
            val cfg = WebViewStartUpConfig.Builder { r -> Thread(r, "webview-start").start() }.setShouldRunUiThreadStartUpTasks(true).build()
            WebViewCompat.startUpWebView(
                ctx, cfg,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(r: WebViewStartUpResult) = once()
                    override fun onError(e: WebViewStartupException) = once()
                },
            )
        } catch (_: Throwable) {
            once()
        }
    }

    /** 이 웹뷰의 깃털 전용 실행 공간 (지원 안 하면 null → 페이지와 같은 공간에서) */
    fun world(v: WebView): JavaScriptExecutionWorld? = if (!worlds) null else try {
        WebViewCompat.getExecutionWorld(v, "feather")
    } catch (_: Throwable) {
        null
    }

    /** 문서 시작 스크립트를 깃털 공간에 (공간이 없으면 페이지 공간에) */
    @SuppressLint("RequiresFeature")
    fun addScriptIn(v: WebView, js: String, origins: Set<String>, w: JavaScriptExecutionWorld?): ScriptHandler? {
        if (w == null) return addScript(v, js, origins)
        return try {
            WebViewCompat.addJavaScriptOnEvent(v, js, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, w)
        } catch (_: Throwable) {
            addScript(v, js, origins)
        }
    }

    /** 페이지 → 앱 메시지 (답장 통로 포함) — w가 있으면 깃털 공간에만 보이는 이름으로 */
    @SuppressLint("RequiresFeature")
    fun addListenerIn(v: WebView, name: String, origins: Set<String>, w: JavaScriptExecutionWorld?, on: (String, Uri, Boolean, JavaScriptReplyProxy) -> Unit): Boolean {
        if (!listener) return false
        val l = WebViewCompat.WebMessageListener { _, msg, origin, main, reply -> msg.data?.let { on(it, origin, main, reply) } }
        return try {
            if (w != null) WebViewCompat.addWebMessageListener(v, name, origins, w, l) else WebViewCompat.addWebMessageListener(v, name, origins, l)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 실행 결과를 쓰지 않을 때 넘기는 빈 받을 곳 */
    private val NO_RESULT = object : WebViewOutcomeReceiver<String?, JavaScriptExecutionException> {
        override fun onResult(r: String?) {}
        override fun onError(e: JavaScriptExecutionException) {}
    }

    /** 메시지를 보낸 틀·공간에서 스크립트 실행 (지원 안 하면 false) */
    @SuppressLint("RequiresFeature")
    fun runIn(reply: JavaScriptReplyProxy, js: String): Boolean {
        if (!worlds) return false
        return try {
            // 결과 받을 곳을 비워 두면(null) 웹뷰 158이 확인 없이 불러 앱이 꺼짐 — 빈 받을 곳을 꼭 넘김
            reply.executeJavaScript(js, NO_RESULT)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 가장 큰 내용이 그려진 시간(LCP, ms) 알림 — 평균 표시 시간 통계용 */
    @SuppressLint("RequiresFeature")
    fun onPaint(v: WebView, lcp: (Long) -> Unit) {
        if (!has(WebViewFeature.NAVIGATION_LISTENER)) return
        try {
            WebViewCompat.addNavigationListener(
                v,
                object : NavigationListener {
                    override fun onLargestContentfulPaintMillis(page: Page, ms: Long) = lcp(ms)
                },
            )
        } catch (_: Throwable) {
        }
    }

    /** 탭 기록 저장 — 크기를 400KB로 묶음 (큰 폼 데이터가 있어도 메모리·디스크를 덜 씀) */
    @SuppressLint("RequiresFeature")
    fun saveState(v: WebView): android.os.Bundle? {
        val b = android.os.Bundle()
        return try {
            if (has(WebViewFeature.SAVE_STATE)) WebViewCompat.saveState(v, b, 400_000, true) else v.saveState(b)
            b
        } catch (_: Throwable) {
            null
        }
    }

    /** 살아 있는 탭이 없을 때 웹 엔진 렌더러를 미리 띄움 (다음 페이지가 빨리 뜸) */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [Profile.ExperimentalWarmUpRendererProcess::class])
    fun warmUp() {
        if (!has(WebViewFeature.WARM_UP_RENDERER_PROCESS)) return
        try {
            profile(Profile.DEFAULT_PROFILE_NAME)?.warmUpRendererProcess()
        } catch (_: Throwable) {
        }
    }

    /** 곧 열 주소를 미리 받아 둠 (같은 주소를 열면 받아 둔 것을 씀) — 지원 안 하면 false */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [Profile.ExperimentalUrlPrefetch::class])
    @Suppress("DEPRECATION")
    fun prefetch(url: String, secret: Boolean): Boolean {
        if (!has(WebViewFeature.PROFILE_URL_PREFETCH) || !url.startsWith("https://")) return false
        val p = profile(if (secret) SECRET else Profile.DEFAULT_PROFILE_NAME) ?: return false
        return try {
            p.prefetchUrlAsync(url, null, null, object : WebViewOutcomeReceiver<Void?, PrefetchException> {
                override fun onResult(r: Void?) {}
                override fun onError(e: PrefetchException) {}
            })
            true
        } catch (_: Throwable) {
            false
        }
    }

    const val SECRET = "secret"

    /** 비밀 탭: 쿠키·저장소가 따로인 프로필 (웹뷰를 만든 바로 뒤, 다른 일보다 먼저) */
    fun useSecret(v: WebView): Boolean {
        if (!profiles) return false
        return try {
            WebViewCompat.setProfile(v, SECRET)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 비밀 탭을 모두 닫으면 프로필째 지움 (안 되면 쿠키·저장소만) */
    fun dropSecret() {
        if (!profiles) return
        try {
            val ps = ProfileStore.getInstance()
            val p = ps.getProfile(SECRET) ?: return
            try {
                p.cookieManager.removeAllCookies(null)
                p.webStorage.deleteAllData()
            } catch (_: Throwable) {
            }
            ps.deleteProfile(SECRET)
        } catch (_: Throwable) {
        }
    }

    private fun profile(name: String): Profile? = if (!profiles) null else try {
        if (name == Profile.DEFAULT_PROFILE_NAME) ProfileStore.getInstance().getProfile(name) else ProfileStore.getInstance().getOrCreateProfile(name)
    } catch (_: Throwable) {
        null
    }

    /** 웹 페이지에 '추적하지 마세요(GPC)' 머리글 보내기 */
    fun gpcHeader(on: Boolean, name: String = Profile.DEFAULT_PROFILE_NAME) {
        if (!headers) return
        val p = profile(name) ?: return
        try {
            p.clearCustomHeader("Sec-GPC")
            if (on) p.addCustomHeader(CustomHeader("Sec-GPC", "1", setOf("*")))
        } catch (_: Throwable) {
        }
    }

    /** 데이터 절약: 사이트에 'Save-Data: on' 머리글을 보내 가벼운 페이지를 받음 (반응하는 사이트만) */
    fun saveDataHeader(on: Boolean, name: String = Profile.DEFAULT_PROFILE_NAME) {
        if (!headers) return
        val p = profile(name) ?: return
        try {
            p.clearCustomHeader("Save-Data")
            if (on) p.addCustomHeader(CustomHeader("Save-Data", "on", setOf("*")))
        } catch (_: Throwable) {
        }
    }

    /**
     * 사이트가 페이지에 적어 둔 '다음 페이지 미리 그리기'(Speculation Rules)를 따름
     * 워드프레스·쇼핑몰·검색 결과 등이 쓰고, 누르는 순간 다음 페이지가 뜸 — 데이터 절약 때는 끔
     */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [WebSettingsCompat.ExperimentalSpeculativeLoading::class])
    fun speculate(s: WebSettings, on: Boolean) {
        if (!has(WebViewFeature.SPECULATIVE_LOADING)) return
        try {
            WebSettingsCompat.setSpeculativeLoadingStatus(s, if (on) WebSettingsCompat.SPECULATIVE_LOADING_PRERENDER_ENABLED else WebSettingsCompat.SPECULATIVE_LOADING_DISABLED)
        } catch (_: Throwable) {
        }
    }

    /**
     * 주소를 이 탭 뒤에서 미리 그려 둠 — 같은 주소를 loadUrl 하면 그려 둔 화면으로 바로 바뀜
     * 취소 신호를 돌려줌 (지원 안 하면 null)
     */
    @SuppressLint("RequiresFeature")
    fun prerender(v: WebView, url: String): android.os.CancellationSignal? {
        if (!has(WebViewFeature.PRERENDER_WITH_URL) || !url.startsWith("https://")) return null
        val c = android.os.CancellationSignal()
        return try {
            WebViewCompat.prerenderUrlAsync(v, url, c, v.context.mainExecutor, object : PrerenderOperationCallback {
                override fun onPrerenderActivated() {}
                override fun onError(e: PrerenderException) {}
            })
            c
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * HTTP/3(QUIC)를 지원한다고 알려진 곳은 처음부터 HTTP/3로 연결 (첫 연결 왕복을 줄임)
     * 웹 엔진이 다른 곳은 스스로 배워 둠(Alt-Svc) — 여기선 자주 가고 확실한 곳만
     */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [Profile.ExperimentalAddQuicHints::class])
    fun quicHints() {
        if (!has(WebViewFeature.ADD_QUIC_HINTS_V1)) return
        val p = profile(Profile.DEFAULT_PROFILE_NAME) ?: return
        try {
            p.preferQuicFor(QUIC)
        } catch (_: Throwable) {
        }
    }

    private val QUIC = setOf(
        "https://www.google.com", "https://www.google.co.kr", "https://www.gstatic.com", "https://fonts.gstatic.com", "https://fonts.googleapis.com",
        "https://www.youtube.com", "https://m.youtube.com", "https://i.ytimg.com", "https://www.googleapis.com", "https://lh3.googleusercontent.com",
        "https://www.facebook.com", "https://m.facebook.com", "https://www.instagram.com",
    )

    /** 누르기 직전 미리 연결 (DNS·TLS) — 지원 안 하면 false */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [Profile.ExperimentalPreconnect::class])
    fun preconnect(url: String, secret: Boolean): Boolean {
        if (!has(WebViewFeature.PRECONNECT)) return false
        val p = profile(if (secret) SECRET else Profile.DEFAULT_PROFILE_NAME) ?: return false
        return try {
            p.preconnect(url)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 뒤로·앞으로 갈 때 페이지를 다시 받지 않고 바로 보여 줌 (메모리를 위해 2쪽, 2분까지) */
    @SuppressLint("RequiresFeature")
    @androidx.annotation.OptIn(markerClass = [WebSettingsCompat.ExperimentalBackForwardCacheSettings::class])
    fun backForwardCache(s: WebSettings) {
        if (!has(WebViewFeature.BACK_FORWARD_CACHE)) return
        try {
            WebSettingsCompat.setBackForwardCacheEnabled(s, true)
            if (has(WebViewFeature.BACK_FORWARD_CACHE_SETTINGS_EXPERIMENTAL_V3)) {
                WebSettingsCompat.getBackForwardCacheSettings(s)?.let {
                    it.setMaxPagesInCache(2)
                    it.setTimeoutSeconds(120)
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** 문서 시작 스크립트 넣기 (실패하면 null) */
    fun addScript(v: WebView, js: String, origins: Set<String>): ScriptHandler? {
        if (!docStart || js.isEmpty()) return null
        return try {
            WebViewCompat.addDocumentStartJavaScript(v, js, origins)
        } catch (_: Throwable) {
            null
        }
    }

    /** 페이지 → 앱 메시지 받기 (영상 재생 상태·요소 고르기) */
    fun addListener(v: WebView, name: String, origins: Set<String>, on: (String, Uri, Boolean) -> Unit): Boolean {
        if (!listener) return false
        return try {
            WebViewCompat.addWebMessageListener(v, name, origins) { _, msg, origin, main, _ -> msg.data?.let { on(it, origin, main) } }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun removeListener(v: WebView, name: String) {
        if (!listener) return
        try {
            WebViewCompat.removeWebMessageListener(v, name)
        } catch (_: Throwable) {
        }
    }
}
