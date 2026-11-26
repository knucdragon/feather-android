package com.featherx.browser

import android.content.Context
import android.content.SharedPreferences
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** 설정 (안드로이드 SharedPreferences) — 키 이름은 ShieldJob(따로 떨어진 프로세스)과 함께 씀 */
class Prefs(ctx: Context) {
    val p: SharedPreferences = ctx.getSharedPreferences("feather", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = p.getBoolean(key, def)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) = p.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = p.getInt(key, def)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) = p.edit().putInt(key, value).apply()
    }

    private fun str(key: String, def: String) = object : ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = p.getString(key, def) ?: def
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) = p.edit().putString(key, value).apply()
    }

    private fun set(key: String) = object : ReadWriteProperty<Prefs, Set<String>> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): Set<String> = p.getStringSet(key, emptySet()) ?: emptySet()
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Set<String>) = p.edit().putStringSet(key, HashSet(value)).apply()
    }

    var engineId by str("engine", "naver")
    /** restore: 지난 탭 이어서 · newtab: 새 탭으로 시작 */
    var startup by str("startup", "restore")
    var webDark by bool("web_dark", false)
    var textZoom by int("text_zoom", 100)
    var shield by bool("shield", true)
    /** 안 보는 탭을 잠재울 시간(분), 0이면 잠재우지 않음 */
    var sleepMin by int("sleep_min", 10)
    var mailUrl by str("mail_url", DEFAULT_MAIL)
    /** 회사 메일을 Gmail 앱으로 (설치돼 있을 때) */
    var gmailApp by bool("gmail_app", true)
    /** 지금까지 막은 수 (아직 쓰지 않은 몫 포함) */
    val blockedTotal: Long get() = p.getLong("blocked_total", 0) + pBlocked.get()
    /** 차단을 끈 사이트 */
    var shieldOff by set("shield_off")

    // ── 막대 ──
    /** bottom · top */
    var barPos by str("bar_pos", "bottom")
    /** 스크롤하면 막대 숨기기 (아래 막대일 때) */
    var barHide by bool("bar_hide", true)
    /** 막대에 둘 버튼 하나: home·newtab·secret·share·bookmark·reader·forward·reload·translate·find·none */
    var barButton by str("bar_button", "home")

    // ── 방패·개인정보 ──
    var annoy by bool("annoy", true)
    var social by bool("social", false)
    var strict by bool("strict", false)
    var ytShorts by bool("yt_shorts", false)
    var ytRelated by bool("yt_related", false)
    var autoUpdate by bool("auto_update", true)
    var linkClean by bool("link_clean", true)
    var httpsUp by bool("https_up", true)
    /** HTTPS가 안 돼 http로 여는 사이트 */
    var httpOk by set("http_ok")
    var gpc by bool("gpc", true)
    var safeBrowsing by bool("safe_browsing", true)
    /** 제3자 쿠키 막기 (기본 켬 — 로그인·결제 창과 허용한 사이트는 예외) */
    var block3pCookies by bool("block_3p_cookies", true)
    /** 제3자 쿠키를 허용한 사이트 */
    var cookieOk by set("cookie_ok")
    /** 피싱·악성 사이트 경고 */
    var badSites by bool("bad_sites", true)
    /** 쿠키 동의창 자동 거절 */
    var cookieAuto by bool("cookie_auto", true)
    /** 구글 로그인 팝업(One Tap) 숨기기 */
    var oneTap by bool("one_tap", true)
    /** 사용자가 더한 차단 목록 주소 (줄마다 하나) */
    var customLists by str("custom_lists", "")
    val consentTotal: Long get() = p.getLong("consent_total", 0) + pConsent.get()
    /** 가장 큰 내용이 그려지기까지 걸린 시간 합·횟수 (평균 표시 시간) */
    val lcpSum: Long get() = p.getLong("lcp_sum", 0) + pLcpSum.get()
    val lcpN: Int get() = p.getInt("lcp_n", 0) + pLcpN.get()

    // ── 통계: 페이지마다 설정 파일 전체를 다시 쓰지 않게 메모리에 모았다가 화면을 떠날 때 한 번에 씀 ──
    fun addBlocked(n: Long) { if (n > 0) pBlocked.addAndGet(n) }
    fun addConsent() { pConsent.incrementAndGet() }
    fun addLcp(ms: Long) { pLcpSum.addAndGet(ms); pLcpN.incrementAndGet() }

    fun flushStats() {
        val b = pBlocked.getAndSet(0)
        val c = pConsent.getAndSet(0)
        val s = pLcpSum.getAndSet(0)
        val n = pLcpN.getAndSet(0)
        if (b == 0L && c == 0L && n == 0) return
        p.edit()
            .putLong("blocked_total", p.getLong("blocked_total", 0) + b)
            .putLong("consent_total", p.getLong("consent_total", 0) + c)
            .putLong("lcp_sum", p.getLong("lcp_sum", 0) + s)
            .putInt("lcp_n", p.getInt("lcp_n", 0) + n)
            .apply()
    }
    var prefetch by bool("prefetch", true)
    /** 사이트가 알려 주는 다음 페이지 미리 그리기 (Speculation Rules) */
    var speculate by bool("speculate", true)
    /** 데이터 절약: off · metered(모바일 데이터에서만) · on(늘) */
    var saver by str("saver", "off")
    /** 스크립트(자바스크립트)를 끈 사이트 */
    var jsOff by set("js_off")
    /** 항상 PC 버전으로 여는 사이트 */
    var desktopSites by set("desktop_sites")
    /** 탭을 모두 닫으면 쿠키를 지우는 사이트 */
    var forget by set("forget")
    /** 앱·스토어로 몰래 넘기기 막기 */
    var blockAppRedirect by bool("block_app_redirect", true)
    /** 다른 앱으로 열기 전에 묻기 */
    var askApp by bool("ask_app", true)

    // ── 비밀 탭·종료 ──
    var secretLock by bool("secret_lock", true)
    /** 앱 전체 잠금 (30초 넘게 떠나 있다 돌아오면 지문·화면 잠금) */
    var appLock by bool("app_lock", false)
    /** 앱을 떠나고 이 분이 지나면 모두 지우기 (0이면 안 함) */
    var fireAfter by int("fire_after", 0)
    /** 앱을 떠난 때 (벽시계) */
    var leftAt: Long
        get() = p.getLong("left_at", 0)
        set(v) = p.edit().putLong("left_at", v).apply()
    var clearOnExit by bool("clear_on_exit", false)
    /** 종료할 때 지울 것: history·cache·cookies·tabs */
    var clearWhat: Set<String>
        get() = p.getStringSet("clear_what", null) ?: setOf("history", "cache", "tabs")
        set(v) = p.edit().putStringSet("clear_what", HashSet(v)).apply()

    // ── 영상 ──
    var pip by bool("pip", true)
    var bgPlay by bool("bg_play", false)
    var videoGestures by bool("video_gestures", true)

    // ── 화면·편의 ──
    var suggest by bool("suggest", true)
    var fullUrl by bool("full_url", false)
    var forceZoom by bool("force_zoom", false)
    var hideStatus by bool("hide_status", false)
    var pullRefresh by bool("pull_refresh", true)
    var scrollButtons by bool("scroll_buttons", true)
    /** 오래된 탭 자동 닫기 (일), 0이면 안 함 */
    var autoCloseDays by int("auto_close_days", 0)
    /** 사이트별 글자 크기 "host=zoom" */
    var siteZoom by set("site_zoom")
    /** 사용자가 더한 검색 엔진 (JSON 배열) */
    var customEngines by str("custom_engines", "[]")

    var engine: Engine
        get() = Engine.of(engineId)
        set(v) { engineId = v.id }

    fun zoomFor(host: String?): Int {
        if (host == null) return textZoom
        val h = host.removePrefix("www.")
        return siteZoom.firstOrNull { it.substringBefore('=') == h }?.substringAfter('=')?.toIntOrNull() ?: textZoom
    }

    fun setZoom(host: String, z: Int) {
        val h = host.removePrefix("www.")
        val rest = siteZoom.filter { it.substringBefore('=') != h }.toMutableSet()
        if (z != textZoom) rest += "$h=$z"
        siteZoom = rest
    }

    fun shieldOpts() = ShieldSet.Opts(annoy, social, strict)

    companion object {
        private val pBlocked = java.util.concurrent.atomic.AtomicLong()
        private val pConsent = java.util.concurrent.atomic.AtomicLong()
        private val pLcpSum = java.util.concurrent.atomic.AtomicLong()
        private val pLcpN = java.util.concurrent.atomic.AtomicInteger()
        const val DEFAULT_MAIL = "https://mail.google.com/"
    }
}

/** 사용자가 더한 검색 엔진 */
fun Engines.custom(p: Prefs): List<CustomEngine> = parse(p.customEngines)
