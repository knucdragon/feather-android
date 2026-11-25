package com.featherx.browser

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.CustomHeader
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * androidx.webkit 기능 모음 — 폰의 웹 엔진(WebView)이 지원할 때만 씀 (오래된 엔진이면 조용히 건너뜀)
 * 뒤로 가기 캐시·문서 시작 스크립트·비밀 탭용 프로필·미리 연결·요청 헤더
 */
object Wk {
    private fun has(f: String) = try { WebViewFeature.isFeatureSupported(f) } catch (_: Throwable) { false }

    val docStart by lazy { has(WebViewFeature.DOCUMENT_START_SCRIPT) }
    val listener by lazy { has(WebViewFeature.WEB_MESSAGE_LISTENER) }
    val profiles by lazy { has(WebViewFeature.MULTI_PROFILE) }
    val headers by lazy { has(WebViewFeature.CUSTOM_REQUEST_HEADERS) }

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
