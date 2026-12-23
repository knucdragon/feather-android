package com.featherx.tube

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * 깃털 튜브 첫 화면
 * 위: 로고·소리 나가는 곳·검색·설정 / 가운데: 유튜브 웹(홈·쇼츠) 또는 깃털 튜브 화면(구독·내 페이지)
 * 아래: 작은 플레이어 + 탭(홈·쇼츠·구독·내 페이지) / 그 위에 영상 보기 화면
 */
open class MainActivity : Activity() {
    enum class Tab { HOME, SHORTS, SUBS, ME }

    /** 안드로이드 오토 화면에서 뜬 깃털 튜브인지 */
    open val isCar: Boolean get() = false

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var col: LinearLayout
    private lateinit var topNormal: LinearLayout
    /** 쇼츠를 볼 때만 보이는 '가로로 크게' */
    private lateinit var wideBtn: View
    private lateinit var topSearch: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var body: FrameLayout
    private lateinit var pagesHost: FrameLayout
    private lateinit var suggestScroll: ScrollView
    private lateinit var suggestCol: LinearLayout
    private lateinit var miniWrap: LinearLayout
    private lateinit var barVideo: FrameLayout
    // 떠 있는 작은 플레이어 (끌어서 옮기기 · 두 손가락으로 크기)
    private lateinit var floatBox: FrameLayout
    private lateinit var floatVideo: FrameLayout
    private lateinit var floatPoster: ImageView
    private lateinit var floatPlay: ImageView
    private lateinit var floatBar: View
    private var floatOn = false

    /** 작은 플레이어에서 영상을 그릴 곳 (떠 있는 창 / 아래 막대) */
    val miniVideo: FrameLayout get() = if (Prefs.miniFloat) floatVideo else barVideo
    private lateinit var miniPoster: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: ImageView
    private lateinit var miniBar: View
    private lateinit var nav: LinearLayout
    private lateinit var routeChip: LinearLayout
    private lateinit var routeEmoji: TextView
    private lateinit var routeLabel: TextView
    /** 유튜브 웹(쇼츠·검색·채널) — 처음 쓸 때 만듦 (웹 엔진은 무거워서, 홈만 볼 땐 아예 띄우지 않음) */
    private var webInst: Web? = null
    val web: Web
        get() = webInst ?: Web(this).also { w ->
            webInst = w
            w.view.visibility = if (pagesHost.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            body.addView(w.view, 0, Ui.flp(-1, -1))
        }
    private val webShown: Boolean get() = webInst?.view?.visibility == View.VISIBLE
    lateinit var watch: Watch
        private set
    private var homePage: HomePage? = null
    private var subsPage: SubsPage? = null
    private var mePage: MePage? = null
    private var tab = Tab.HOME
    private var controller: ListenableFuture<MediaController>? = null
    private var custom: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var started = false
    private var insetTop = 0
    private var insetBottom = 0
    private var suggestToken = 0
    private val navItems = ArrayList<Triple<Tab, ImageView, TextView>>()
    private var subsBadge: TextView? = null
    private val onCar: () -> Unit = { runOnUiThread { updateRouteChip(); updatePassenger() } }
    private lateinit var passBar: LinearLayout
    private lateinit var passText: TextView
    private var passengerOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        edgeToEdge()
        build()
        setContentView(root)
        CarState.listeners.add(onCar)
        selectTab(Tab.HOME, false)
        handleIntent(intent)
        // 이미 재생 중(오토에서 고른 영상 등)이면 작은 플레이어로
        if (Hub.peek()?.currentMediaItem != null) {
            ensureSession()
            watch.syncFromPlayer(isCar)
        }
        // 플레이어·재생 서비스는 첫 화면을 그린 뒤 한가할 때 미리 (앱이 빨리 뜨고, 영상은 바로 틀 수 있게)
        android.os.Looper.myQueue().addIdleHandler {
            if (!isFinishing && !isDestroyed) {
                Hub.player(this)
                if (started) watch.attach()
                ensureSession()
            }
            false
        }
    }

    /** 재생 서비스에 연결 (알림·잠금 화면·블루투스 버튼) — 한 번만 */
    fun ensureSession() {
        if (controller != null) return
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    // ── 화면 짜기 ──
    private fun build() {
        root = FrameLayout(this)
        root.setBackgroundColor(Ui.bg)
        col = Ui.lin(this)
        root.addView(col, Ui.flp(-1, -1))

        // 위 막대
        val top = FrameLayout(this)
        topNormal = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(this@MainActivity, 14), 0, Ui.dp(this@MainActivity, 4), 0) }
        // 깃털x 캐릭터 '깃털이' (깃털 튜브: 분홍 + 텔레비전 / 카튜브: 주황 + 자동차)
        val logo = ImageView(this).apply { setImageResource(R.drawable.logo_char) }
        topNormal.addView(logo, Ui.lp(Ui.dp(this, 32), Ui.dp(this, 32)))
        topNormal.addView(Ui.tv(this, Brand.name, 20f, Ui.fg, Ui.title(this)).apply { letterSpacing = -0.03f }, Ui.lp(-2, -2).apply { marginStart = Ui.dp(this@MainActivity, 6) })
        topNormal.setOnClickListener { selectTab(Tab.HOME, true) }
        topNormal.addView(View(this), Ui.lp(0, 1, 1f))
        routeChip = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply {
            setPadding(Ui.dp(this@MainActivity, 10), 0, Ui.dp(this@MainActivity, 12), 0)
            minimumHeight = Ui.dp(this@MainActivity, 32)
            Ui.press(this, Ui.rect(Ui.soft, Ui.dp(this@MainActivity, 16).toFloat()), Ui.dp(this@MainActivity, 16).toFloat())
            setOnClickListener { openSettings() }
        }
        routeEmoji = Ui.emo(this, "🎧", 14f)
        routeLabel = Ui.tv(this, "", 12.5f, Ui.fg, Ui.semi(this))
        routeChip.addView(routeEmoji)
        routeChip.addView(routeLabel, Ui.lp(-2, -2).apply { marginStart = Ui.dp(this@MainActivity, 5) })
        topNormal.addView(routeChip, Ui.lp(-2, Ui.dp(this, 32)).apply { marginEnd = Ui.dp(this@MainActivity, 4) })
        wideBtn = Ui.icon(this, R.drawable.ic_rotate, Ui.fg, desc = "가로로 크게") { shortsWide() }.apply { visibility = View.GONE }
        topNormal.addView(wideBtn)
        topNormal.addView(Ui.icon(this, R.drawable.ic_search, Ui.fg, desc = "검색") { openSearch() })
        topNormal.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg, desc = "설정") { openSettings() })
        top.addView(topNormal, Ui.flp(-1, -1))

        topSearch = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4), 0); visibility = View.GONE }
        topSearch.addView(Ui.icon(this, R.drawable.ic_back, Ui.fg, desc = "닫기") { closeSearch() })
        searchBox = EditText(this).apply {
            hint = "유튜브 검색"
            setHintTextColor(Ui.fg3)
            setTextColor(Ui.fg)
            textSize = 16f
            typeface = Ui.reg(this@MainActivity)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = Ui.rect(Ui.soft, Ui.dp(this@MainActivity, 20).toFloat())
            setPadding(Ui.dp(this@MainActivity, 16), 0, Ui.dp(this@MainActivity, 16), 0)
            setOnEditorActionListener { _, id, ev ->
                if (ev == null || ev.action == KeyEvent.ACTION_DOWN) submitSearch(text.toString())
                true
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (topSearch.visibility == View.VISIBLE) suggest(s?.toString() ?: "")
                }
            })
        }
        topSearch.addView(searchBox, Ui.lp(0, Ui.dp(this, 40), 1f))
        topSearch.addView(Ui.icon(this, R.drawable.ic_close, Ui.fg2, desc = "지우기") { searchBox.setText("") })
        top.addView(topSearch, Ui.flp(-1, -1))
        col.addView(top, Ui.lp(-1, Ui.dp(this, 56)))

        // 동승자 모드 안내 막대 (오토 연결 중 폰 깃털 튜브)
        passBar = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply {
            visibility = View.GONE
            background = Ui.rect(Ui.blueSoft, Ui.dp(this@MainActivity, 12).toFloat())
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 8))
            setOnClickListener { openSettings() }
        }
        passBar.addView(Ui.emo(this, "🛋️", 16f))
        passText = Ui.tv(this, "", 13f, Ui.fg, Ui.semi(this), 2)
        passBar.addView(passText, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(this@MainActivity, 8) })
        col.addView(passBar, Ui.lp(-1, -2).apply { setMargins(Ui.dp(this@MainActivity, 12), 0, Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 6)) })

        // 가운데 (유튜브 웹은 처음 쓸 때 맨 아래에 붙음)
        body = FrameLayout(this)
        pagesHost = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(Ui.bg) }
        body.addView(pagesHost, Ui.flp(-1, -1))
        suggestCol = Ui.lin(this)
        suggestScroll = ScrollView(this).apply { visibility = View.GONE; setBackgroundColor(Ui.bg); addView(suggestCol) }
        body.addView(suggestScroll, Ui.flp(-1, -1))
        col.addView(body, Ui.lp(-1, 0, 1f))

        // 작은 플레이어
        miniWrap = Ui.lin(this).apply { visibility = View.GONE; setBackgroundColor(Ui.bg) }
        miniBar = View(this).apply { setBackgroundColor(Ui.RED) }
        val barBox = FrameLayout(this).apply { setBackgroundColor(Ui.line) }
        barBox.addView(miniBar, Ui.flp(0, -1))
        miniWrap.addView(barBox, Ui.lp(-1, Ui.dp(this, 2)))
        val mini = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
        barVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        miniPoster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        barVideo.addView(miniPoster, Ui.flp(-1, -1))
        mini.addView(barVideo, Ui.lp(Ui.dp(this, 112), Ui.dp(this, 63)))
        val mt = Ui.lin(this)
        miniTitle = Ui.tv(this, "", 13.5f, Ui.fg, Ui.semi(this), 1)
        miniSub = Ui.tv(this, "", 12f, Ui.fg2, null, 1).apply { setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0) }
        mt.addView(miniTitle)
        mt.addView(miniSub)
        mini.addView(mt, Ui.lp(0, -2, 1f).apply { setMargins(Ui.dp(this@MainActivity, 12), 0, Ui.dp(this@MainActivity, 4), 0) })
        miniPlay = Ui.icon(this, R.drawable.ic_pause, Ui.fg, desc = "재생/멈춤") { togglePlay() }
        mini.addView(miniPlay)
        mini.addView(Ui.icon(this, R.drawable.ic_close, Ui.fg, desc = "닫기") { watch.close() })
        mini.setOnClickListener { watch.expand() }
        miniWrap.addView(mini, Ui.lp(-1, Ui.dp(this, 63)))
        miniWrap.addView(View(this).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
        col.addView(miniWrap, Ui.lp(-1, -2))

        // 아래 탭
        nav = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setBackgroundColor(Ui.bg) }
        col.addView(View(this).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
        addNav(Tab.HOME, "홈")
        addNav(Tab.SHORTS, "쇼츠")
        addNav(Tab.SUBS, "구독")
        addNav(Tab.ME, "내 페이지")
        col.addView(nav, Ui.lp(-1, -2))

        buildFloat()

        // 영상 보기 화면 (맨 위)
        watch = Watch(this)
        root.addView(watch.root, Ui.flp(-1, -1))

        root.setOnApplyWindowInsetsListener { _, ins -> applyInsets(ins); ins }
        updateNav()
        updateRouteChip()
    }

    private fun addNav(t: Tab, label: String) {
        val item = Ui.lin(this, true, Gravity.CENTER)
        val ic = ImageView(this)
        val tv = Ui.tv(this, label, 10.5f, Ui.fg, null)
        val icBox = FrameLayout(this)
        icBox.addView(ic, Ui.flp(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.CENTER))
        if (t == Tab.SUBS) {
            // 구독 채널 새 영상 수
            val b = Ui.tv(this, "", 9.5f, Color.WHITE, Ui.semi(this)).apply {
                gravity = Gravity.CENTER
                background = Ui.rect(Ui.RED, Ui.dp(this@MainActivity, 8).toFloat())
                setPadding(Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4), 0)
                minWidth = Ui.dp(this@MainActivity, 16)
                visibility = View.GONE
            }
            icBox.addView(b, Ui.flp(-2, Ui.dp(this, 16), Gravity.TOP or Gravity.END))
            subsBadge = b
        }
        item.addView(icBox, Ui.lp(Ui.dp(this, 44), Ui.dp(this, 26)))
        item.addView(tv, Ui.lp(-2, -2).apply { topMargin = Ui.dp(this@MainActivity, 3) })
        Ui.press(item, null, Ui.dp(this, 24).toFloat())
        item.setOnClickListener { selectTab(t, true) }
        nav.addView(item, Ui.lp(0, Ui.dp(this, 56), 1f))
        navItems.add(Triple(t, ic, tv))
    }

    private fun updateNav() {
        navItems.forEach { (t, ic, tv) ->
            val on = t == tab
            ic.setImageResource(
                when (t) {
                    Tab.HOME -> if (on) R.drawable.ic_home else R.drawable.ic_home_o
                    Tab.SHORTS -> if (on) R.drawable.ic_bolt else R.drawable.ic_bolt_o
                    Tab.SUBS -> if (on) R.drawable.ic_subs else R.drawable.ic_subs_o
                    Tab.ME -> if (on) R.drawable.ic_me else R.drawable.ic_me_o
                },
            )
            ic.imageTintList = android.content.res.ColorStateList.valueOf(Ui.fg)
            tv.typeface = if (on) Ui.semi(this) else Ui.reg(this)
            tv.setTextColor(if (on) Ui.fg else Ui.fg2)
        }
    }

    // ── 가장자리까지 그리기·여백 ──
    @Suppress("DEPRECATION")
    private fun edgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            (if (Ui.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
    }

    @Suppress("DEPRECATION")
    private fun applyInsets(ins: WindowInsets) {
        val top: Int
        val bottom: Int
        val left: Int
        val right: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = ins.getInsets(WindowInsets.Type.ime())
            top = bars.top
            bottom = maxOf(bars.bottom, ime.bottom)
            left = bars.left
            right = bars.right
        } else {
            top = ins.systemWindowInsetTop
            bottom = ins.systemWindowInsetBottom
            left = ins.systemWindowInsetLeft
            right = ins.systemWindowInsetRight
        }
        insetTop = top
        insetBottom = bottom
        col.setPadding(left, top, right, bottom)
        watch.setInsets(top, bottom)
    }

    /** 전체 화면: 상태·탐색 막대 숨김 */
    @Suppress("DEPRECATION")
    fun immersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (on) {
                c.hide(WindowInsets.Type.systemBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                c.show(WindowInsets.Type.systemBars())
            }
        } else {
            val base = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            window.decorView.systemUiVisibility = if (on) base or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            else base or (if (Ui.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
        }
    }

    // ── 탭 ──
    fun selectTab(t: Tab, user: Boolean) {
        val prev = tab
        tab = t
        closeSearch()
        when (t) {
            Tab.HOME -> {
                webInst?.pauseMedia()
                val p = homePage ?: HomePage(this).also { homePage = it }
                val again = prev == Tab.HOME && user && pagesHost.visibility == View.VISIBLE
                showPage(p.view)
                if (again) p.toTop() else p.show()
            }
            Tab.SHORTS -> {
                Hub.peek()?.pause()
                showWeb()
                if (prev != Tab.SHORTS || user || !web.url().contains("/shorts")) web.load(Web.SHORTS)
            }
            Tab.SUBS -> {
                webInst?.pauseMedia()
                val p = subsPage ?: SubsPage(this).also { subsPage = it }
                showPage(p.view)
                p.show()
            }
            Tab.ME -> {
                webInst?.pauseMedia()
                val p = mePage ?: MePage(this).also { mePage = it }
                showPage(p.view)
                p.show()
            }
        }
        if (prev == Tab.SHORTS && t != Tab.SHORTS) webInst?.pauseMedia()
        updateNav()
    }

    /** 유튜브 웹 보이기 (쇼츠·검색 결과·채널) */
    private fun showWeb() {
        pagesHost.visibility = View.GONE
        web.view.visibility = View.VISIBLE
        updateOrientation()
    }

    private fun showPage(v: View) {
        pagesHost.removeAllViews()
        Ui.detach(v)
        pagesHost.addView(v, Ui.flp(-1, -1))
        pagesHost.visibility = View.VISIBLE
        webInst?.view?.visibility = View.GONE
        updateOrientation()
    }

    /** 웹 안에서 주소가 바뀜 → 아래 탭 표시, 놓친 영상 주소는 깃털 튜브 플레이어로 */
    fun onWebNav(url: String) {
        val u = Uri.parse(url)
        val id = web.watchId(u)
        if (id != null && Prefs.nativePlayer && id != web.webWatchId) {
            web.pauseMedia()
            if (web.view.canGoBack()) web.view.goBack() else web.load(Web.HOME)
            openVideo(id, 0, null)
            return
        }
        if (pagesHost.visibility == View.VISIBLE) return
        val t = if ((u.path ?: "").startsWith("/shorts")) Tab.SHORTS else Tab.HOME
        if (t != tab) {
            tab = t
            updateNav()
        }
        updateOrientation()
    }

    // ── 화면 방향 (한 곳에서 정함) ──
    /** 지금 유튜브 웹에서 쇼츠를 보는 중 */
    private fun onShorts(): Boolean = webShown && (Uri.parse(webInst?.url() ?: "").path ?: "").startsWith("/shorts")

    /**
     * 영상 전체 화면(버튼·쇼츠 가로로 크게) → 가로 고정 / 쇼츠 → 세로 고정 (유튜브 앱처럼) / 그 밖 → 폰 따라
     * 쇼츠 화면에선 '가로로 크게' 버튼을 보여 줌
     */
    fun updateOrientation() {
        if (!::watch.isInitialized) return
        val watching = watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL
        val shorts = !watching && onShorts()
        if (::wideBtn.isInitialized) wideBtn.visibility = if (shorts && !isCar) View.VISIBLE else View.GONE
        if (isCar) return
        val want = when {
            watch.wantsLandscape() -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            shorts -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (requestedOrientation != want) requestedOrientation = want
    }

    /** 쇼츠 아이디 (/shorts/아이디) */
    private fun shortsId(url: String): String? = Regex("/shorts/([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    /** 쇼츠를 가로로 크게: 보던 쇼츠를 그 자리부터 깃털 튜브 플레이어로 가로 전체 화면 (꽉 채움, 두 손가락으로 원래 크기) */
    private fun shortsWide() {
        val w = webInst ?: return
        val id = shortsId(w.url())
        if (id == null) {
            snack("쇼츠 영상이 열린 뒤에 눌러 주세요", "📱")
            return
        }
        w.view.evaluateJavascript("(function(){var v=document.querySelector('video');return v?Math.floor(v.currentTime*1000):0})()") { r ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val pos = r?.trim('"')?.toDoubleOrNull()?.toLong() ?: 0L
            w.pauseMedia()
            watch.openShortWide(id, pos)
        }
    }

    /** 가로로 크게 보기를 마침 → 그 쇼츠를 웹에서 그 자리부터 이어서 */
    fun shortsWideDone(posMs: Long) {
        val sec = posMs / 1000.0
        webInst?.view?.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){try{v.currentTime=$sec;}catch(e){}v.play();}})()", null)
        updateOrientation()
    }

    // ── 영상 ──
    fun openVideo(id: String, startMs: Long, hint: Vid?) {
        closeSearch()
        if (!Prefs.nativePlayer) {
            openInWeb(id, startMs)
            return
        }
        webInst?.pauseMedia()
        watch.open(id, startMs, hint)
    }

    /** 유튜브 웹 플레이어로 보기 */
    fun openInWeb(id: String, startMs: Long) {
        web.webWatchId = id
        if (tab == Tab.SHORTS) {
            tab = Tab.HOME
            updateNav()
        }
        showWeb()
        val t = if (startMs > 1000) "&t=${startMs / 1000}s" else ""
        web.load(Yt.mwebWatch(id) + t)
    }

    fun openChannel(url: String) {
        if (watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL) watch.collapse()
        tab = Tab.HOME
        updateNav()
        showWeb()
        val u = Uri.parse(url)
        web.load("https://m.youtube.com" + (u.path ?: "/"))
    }

    fun openExternal(u: Uri) {
        val i = Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(Intent(i).setPackage("com.featherx.browser"))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(i)
            } catch (_: Exception) {
                snack("열 수 있는 앱이 없어요", "🤔")
            }
        }
    }

    fun openSettings() = Settings.show(this)

    fun reloadWeb() {
        val w = webInst ?: return
        w.install()
        w.view.reload()
    }

    fun recreateWeb() {
        val old = webInst ?: return
        val url = old.url().ifEmpty { Web.HOME }
        old.destroy()
        webInst = null
        web.load(url)
    }

    // ── 작은 플레이어 ──
    fun showMini(on: Boolean) {
        if (on) floatOn = Prefs.miniFloat
        miniWrap.visibility = if (on && !floatOn) View.VISIBLE else View.GONE
        floatBox.visibility = if (on && floatOn) View.VISIBLE else View.GONE
        if (on && floatOn) placeFloat(false)
        if (on) updateMini()
        tick()
    }

    private fun miniShown() = miniWrap.visibility == View.VISIBLE || floatBox.visibility == View.VISIBLE

    /** 설정에서 작은 플레이어 모양을 바꿈 → 지금 작게 보는 중이면 바로 옮김 */
    fun miniStyleChanged() {
        if (watch.mode != Watch.Mode.MINI) return
        showMini(true)
        watch.remini()
    }

    fun updateMini() {
        if (!miniShown()) return
        val p = Hub.peek()
        val m = p?.currentMediaItem
        val v = m?.let { Hub.vidOf(it) } ?: watch.cur
        val thumb = v?.let { it.thumb.ifEmpty { Yt.thumb(it.id) } }
        val hasVideo = p != null && p.videoSize.width > 0 && Hub.surfaces > 0
        val icon = if (p?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play
        if (floatOn) {
            Img.load(floatPoster, thumb, 480)
            floatPoster.visibility = if (hasVideo) View.GONE else View.VISIBLE
            floatPlay.setImageResource(icon)
        } else {
            miniTitle.text = v?.title ?: ""
            miniSub.text = v?.channel ?: ""
            Img.load(miniPoster, thumb, 320)
            miniPoster.visibility = if (hasVideo) View.GONE else View.VISIBLE
            miniPlay.setImageResource(icon)
        }
    }

    private fun togglePlay() {
        Hub.peek()?.let { p -> if (p.isPlaying) p.pause() else { if (p.playbackState == androidx.media3.common.Player.STATE_ENDED) p.seekTo(0); p.play() } }
    }

    private fun buildFloat() {
        floatBox = FrameLayout(this).apply {
            visibility = View.GONE
            background = Ui.rect(Color.BLACK, Ui.dp(this@MainActivity, 12).toFloat())
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            elevation = Ui.dp(this@MainActivity, 10).toFloat()
        }
        floatVideo = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        floatPoster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        floatVideo.addView(floatPoster, Ui.flp(-1, -1))
        floatBox.addView(floatVideo, Ui.flp(-1, -1))
        // 진행 막대
        val barBox = FrameLayout(this).apply { setBackgroundColor(0x55FFFFFF) }
        floatBar = View(this).apply { setBackgroundColor(Ui.RED) }
        barBox.addView(floatBar, Ui.flp(0, -1))
        floatBox.addView(barBox, Ui.flp(-1, Ui.dp(this, 3), Gravity.BOTTOM))
        // 단추: 재생·멈춤(왼쪽 아래) · 닫기(오른쪽 위)
        fun round(v: View) {
            v.background = Ui.oval(0x99000000.toInt())
        }
        floatPlay = Ui.icon(this, R.drawable.ic_pause, Color.WHITE, size = 34, pad = 7, desc = "재생/멈춤") { togglePlay() }.also { round(it) }
        floatBox.addView(floatPlay, Ui.flp(Ui.dp(this, 34), Ui.dp(this, 34), Gravity.BOTTOM or Gravity.START).apply { setMargins(Ui.dp(this@MainActivity, 6), 0, 0, Ui.dp(this@MainActivity, 8)) })
        val close = Ui.icon(this, R.drawable.ic_close, Color.WHITE, size = 30, pad = 6, desc = "닫기") { watch.close() }.also { round(it) }
        floatBox.addView(close, Ui.flp(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.TOP or Gravity.END).apply { setMargins(0, Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 6), 0) })

        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val scaler = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                val rw = root.width.coerceAtLeast(1)
                Prefs.miniScale = ((floatBox.width * d.scaleFactor) / rw).coerceIn(0.35f, 0.9f)
                placeFloat(false)
                return true
            }
        })
        floatBox.setOnTouchListener(object : View.OnTouchListener {
            var dx = 0f
            var dy = 0f
            var downX = 0f
            var downY = 0f
            var moved = false
            var multi = false

            override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
                scaler.onTouchEvent(e)
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        dx = v.translationX - e.rawX
                        dy = v.translationY - e.rawY
                        moved = false
                        multi = false
                        v.animate().cancel()
                    }
                    android.view.MotionEvent.ACTION_POINTER_DOWN -> multi = true
                    android.view.MotionEvent.ACTION_MOVE -> if (!multi && e.pointerCount == 1) {
                        if (!moved && (Math.abs(e.rawX - downX) > slop || Math.abs(e.rawY - downY) > slop)) moved = true
                        if (moved) {
                            v.translationX = e.rawX + dx
                            v.translationY = e.rawY + dy
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!moved && !multi) watch.expand() else placeFloat(true, fromDrag = true)
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> placeFloat(true, fromDrag = true)
                }
                return true
            }
        })
        root.addView(floatBox, Ui.flp(0, 0, Gravity.TOP or Gravity.START))
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if ((r - l != or_ - ol || b - t != ob - ot) && floatBox.visibility == View.VISIBLE) root.post { placeFloat(false) }
        }
    }

    /**
     * 떠 있는 창 크기·위치 맞추기
     * @param fromDrag 손을 뗀 자리에서 가까운 왼쪽/오른쪽 끝으로 붙이고 위치를 기억
     */
    private fun placeFloat(animate: Boolean, fromDrag: Boolean = false) {
        val rw = root.width
        val rh = root.height
        if (rw == 0 || rh == 0) {
            root.post { if (rw == 0 && root.width > 0) placeFloat(false) }
            return
        }
        val w = (rw * Prefs.miniScale).toInt().coerceIn(Ui.dp(this, 150), (rw * 0.9f).toInt())
        val h = w * 9 / 16
        val lp = floatBox.layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            floatBox.layoutParams = lp
        }
        val m = Ui.dp(this, 10)
        val minX = m.toFloat()
        val maxX = (rw - w - m).toFloat().coerceAtLeast(minX)
        val minY = (insetTop + Ui.dp(this, 56) + m).toFloat()
        val navH = if (::nav.isInitialized && nav.height > 0) nav.height else Ui.dp(this, 56)
        val maxY = (rh - insetBottom - navH - h - m).toFloat().coerceAtLeast(minY)
        if (fromDrag) {
            Prefs.miniX = if (floatBox.translationX + w / 2f < rw / 2f) 0f else 1f
            Prefs.miniY = ((floatBox.translationY - minY) / (maxY - minY).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        val tx = if (Prefs.miniX < 0.5f) minX else maxX
        val ty = minY + (maxY - minY) * Prefs.miniY
        if (animate) floatBox.animate().translationX(tx).translationY(ty).setDuration(180).start()
        else {
            floatBox.translationX = tx
            floatBox.translationY = ty
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val p = Hub.peek()
            if (miniShown() && p != null && started) {
                val d = p.duration
                val frac = if (d > 0) (p.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
                val bar = if (floatOn) floatBar else miniBar
                val full = if (floatOn) floatBox.width else miniWrap.width
                val w = (full * frac).toInt()
                val lp = bar.layoutParams
                if (lp.width != w) {
                    lp.width = w
                    bar.layoutParams = lp
                }
                main.postDelayed(this, 500)
            }
        }
    }

    private fun tick() {
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    fun onWatchShown(expanded: Boolean) {
        statusIcons()
        if (!expanded) updateMini()
        updateOrientation()
    }

    @Suppress("DEPRECATION")
    private fun statusIcons() {
        val light = !Ui.dark
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        }
    }

    // ── 구독 채널 새 영상 ──
    fun updateSubsBadge() {
        val n = NewVideos.count()
        subsBadge?.let {
            it.text = if (n > 99) "99+" else n.toString()
            it.visibility = if (n > 0) View.VISIBLE else View.GONE
        }
    }

    fun openSubsNew() {
        val p = subsPage ?: SubsPage(this).also { subsPage = it }
        if (watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL) watch.collapse()
        selectTab(Tab.SUBS, false)
        p.showNew()
        NewVideos.clearNotification(this)
    }

    /** 구독이 생기면: 새 영상 알림 권한 묻기 + 주기 확인 켜기 */
    fun onSubscribed() {
        NewVideos.schedule(this)
        if (Brand.car) return
        if (Prefs.newAlert && Build.VERSION.SDK_INT >= 33 && !NewVideos.canNotify(this)) {
            try {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 51)
            } catch (_: Exception) {
            }
        }
    }

    // ── 구독 (로그인 없이) ──
    /** 채널 주소로 구독/취소 — 웹 [구독] 버튼·길게 누르기·채널 링크 공유 */
    fun subscribeChannel(url: String, nameHint: String) {
        snack("채널을 확인하는 중이에요", "🔎")
        Yt.io.execute {
            val c = Yt.channel(url, nameHint)
            runOnUiThread {
                val on = Prefs.toggleSub(c)
                Yt.clearFeed()
                watch.refreshSub()
                if (on) onSubscribed() else NewVideos.schedule(this)
                if (tab == Tab.SUBS) subsPage?.show()
                if (tab == Tab.ME) mePage?.show()
                snack(if (on) "${c.name.ifEmpty { "채널" }} 구독했어요 (이 폰에만)" else "${c.name.ifEmpty { "채널" }} 구독을 취소했어요", if (on) "🔔" else "👋")
            }
        }
    }

    /** 영상 길게 누르기 메뉴 */
    fun videoMenu(v: Vid) {
        val subbed = Prefs.isSub(v.channelUrl)
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (v.channelUrl.isNotEmpty()) items += (if (subbed) "👋  ${v.channel} 구독 취소" else "🔔  ${v.channel} 구독") to { subscribeChannel(v.channelUrl, v.channel) }
        items += "▶️  바로 보기" to { openVideo(v.id, 0, v) }
        // 대기열 (재생 중일 때만, 없으면 바로 보기)
        if (Hub.peek()?.currentMediaItem != null && Hub.peek()?.currentMediaItem?.mediaId != v.id) {
            items += "⏭️  다음에 재생" to {
                if (Hub.enqueue(v, true)) snack("다음에 재생해요", "⏭️") else openVideo(v.id, 0, v)
            }
            items += "➕  대기열 끝에 추가" to {
                if (Hub.enqueue(v, false)) snack("대기열에 넣었어요", "➕") else openVideo(v.id, 0, v)
            }
        }
        if (Prefs.history().any { it.id == v.id }) {
            items += "🕘  최근 본 영상에서 빼기" to {
                Prefs.removeHistory(v.id)
                snack("최근 본 영상에서 뺐어요", "🧹")
                if (tab == Tab.ME) mePage?.show()
                if (tab == Tab.HOME) homePage?.show()
            }
        }
        if (v.title.isNotEmpty()) {
            val later = Prefs.isLater(v.id)
            items += (if (later) "🗑️  나중에 볼 동영상에서 빼기" else "💾  나중에 볼 동영상에 저장") to {
                Prefs.toggleLater(v)
                snack(if (later) "목록에서 뺐어요" else "나중에 볼 동영상에 저장했어요", if (later) "👋" else "💾")
                if (tab == Tab.ME) mePage?.show()
            }
        }
        items += "🔗  공유" to {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${v.title}\nhttps://youtu.be/${v.id}"), "공유"))
        }
        if (v.channelUrl.isNotEmpty()) items += "📺  채널 보기" to { openChannel(v.channelUrl) }
        android.app.AlertDialog.Builder(this)
            .setTitle(v.title.take(60))
            .setItems(items.map { it.first }.toTypedArray()) { _, n -> items[n].second() }
            .show()
    }

    /** 유튜브 구독 목록 가져오기 안내 (구글 테이크아웃) */
    fun importGuide() {
        val text = """
            로그인 없이 내 유튜브 구독 목록을 한 번에 가져와요.

            1. takeout.google.com 열기 (구글 로그인)
            2. '모두 선택 해제' → 'YouTube 및 YouTube Music'만 체크
            3. '모든 YouTube 데이터 포함됨' → '구독정보'만 체크
            4. 내보내기 만들기 → 메일로 온 zip 받기
            5. 아래 [파일 고르기]에서 그 zip(또는 안의 csv) 고르기

            NewPipe에서 내보낸 구독 파일(json), 다른 폰 깃털 튜브에서 내보낸 파일도 돼요.
        """.trimIndent()
        android.app.AlertDialog.Builder(this)
            .setTitle("📥 유튜브 구독 가져오기")
            .setMessage(text)
            .setPositiveButton("파일 고르기") { _, _ -> pickImport() }
            .setNeutralButton("테이크아웃 열기") { _, _ -> openExternal(Uri.parse("https://takeout.google.com/takeout/custom/youtube")) }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun pickImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "text/csv", "text/comma-separated-values", "application/json", "text/plain", "application/octet-stream"))
        try {
            startActivityForResult(i, REQ_IMPORT)
        } catch (_: Exception) {
            snack("파일 고르기를 열 수 없어요", "🤔")
        }
    }

    fun exportSubs() {
        if (Prefs.subs().isEmpty()) {
            snack("내보낼 구독이 없어요", "📭")
            return
        }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "깃털튜브-구독.json")
        try {
            startActivityForResult(i, REQ_EXPORT)
        } catch (_: Exception) {
            snack("저장 화면을 열 수 없어요", "🤔")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_IMPORT -> Yt.io.execute {
                val r = runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    SubsIO.parse(bytes)
                }
                runOnUiThread {
                    r.onSuccess { l ->
                        if (l.isEmpty()) snack("파일에서 구독 채널을 찾지 못했어요", "🤔")
                        else {
                            val n = Prefs.addSubs(l)
                            Yt.clearFeed()
                            if (n > 0) onSubscribed()
                            if (tab == Tab.SUBS) subsPage?.show()
                            if (tab == Tab.ME) mePage?.show()
                            snack("구독 ${l.size}개 중 ${n}개를 새로 가져왔어요", "📥")
                        }
                    }.onFailure { snack("파일을 읽지 못했어요", "😥") }
                }
            }
            REQ_EXPORT -> Yt.io.execute {
                val ok = runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(SubsIO.export(Prefs.subs()).toByteArray()) }
                }.isSuccess
                runOnUiThread { snack(if (ok) "구독 목록을 저장했어요" else "저장하지 못했어요", if (ok) "📤" else "😥") }
            }
        }
    }

    // ── 동승자 모드 ──
    /** 오토가 연결되면 폰 깃털 튜브는 동승자용: 안내 막대·큰 재생 버튼·영상 열면 바로 전체 화면·이어폰 빠지면 멈춤 */
    fun updatePassenger() {
        val on = CarState.connected && !isCar && Prefs.passenger
        passBar.visibility = if (on) View.VISIBLE else View.GONE
        passText.text = "동승자 모드 · 영상은 동승자만 봐 주세요"
        watch.setPassenger(on)
        if (on && !passengerOn && started) snack("오토에 연결돼 동승자 모드로 바꿨어요", "🛋️")
        passengerOn = on
    }

    /** 오토 화면이 가려져 영상이 이 화면으로 돌아옴 */
    fun reclaimVideo() {
        if (!started) return
        watch.reattach()
        if (watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL || watch.mode == Watch.Mode.MINI) Hub.upgradeToVideo()
    }

    // ── 소리 나가는 곳 칩 ──
    fun updateRouteChip() {
        val (e, short, _) = AudioOut.route()
        val show = AudioOut.current != null || CarState.connected
        routeChip.visibility = if (show) View.VISIBLE else View.GONE
        routeEmoji.text = e
        routeLabel.text = short
    }

    // ── 검색 ──
    private fun openSearch() {
        topNormal.visibility = View.GONE
        topSearch.visibility = View.VISIBLE
        searchBox.requestFocus()
        searchBox.selectAll()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT)
        suggest(searchBox.text.toString())
    }

    private fun closeSearch() {
        if (!::topSearch.isInitialized || topSearch.visibility != View.VISIBLE) return
        topSearch.visibility = View.GONE
        topNormal.visibility = View.VISIBLE
        suggestScroll.visibility = View.GONE
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(searchBox.windowToken, 0)
    }

    private fun submitSearch(q: String) {
        if (q.isBlank()) return
        closeSearch()
        Yt.idOf(q.trim())?.takeIf { q.contains("youtu") }?.let {
            openVideo(it, 0, null)
            return
        }
        Prefs.addSearch(q)
        tab = Tab.HOME
        updateNav()
        showWeb()
        web.load("https://m.youtube.com/results?search_query=" + Uri.encode(q.trim()))
    }

    private fun suggest(q: String) {
        val t = ++suggestToken
        suggestScroll.visibility = View.VISIBLE
        if (q.isBlank()) {
            // 빈 칸: 최근 검색어 (유튜브처럼)
            val recent = Prefs.searches()
            renderSuggest(recent.take(15), recent.isEmpty(), recent = true)
            return
        }
        main.postDelayed({
            if (t != suggestToken) return@postDelayed
            Yt.io.execute {
                val l = Yt.suggest(q)
                runOnUiThread { if (t == suggestToken) renderSuggest(l, false) }
            }
        }, 150)
    }

    private fun renderSuggest(l: List<String>, empty: Boolean, recent: Boolean = false) {
        suggestCol.removeAllViews()
        if (empty || l.isEmpty()) {
            suggestCol.addView(Rows.state(this, "🔍", "무엇을 볼까요?", "검색어를 넣거나 유튜브 주소를 붙여 넣어도 돼요"))
            return
        }
        l.forEach { s ->
            val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 12)) }
            r.addView(ImageView(this).apply {
                setImageResource(if (recent) R.drawable.ic_refresh else R.drawable.ic_search)
                imageTintList = android.content.res.ColorStateList.valueOf(Ui.fg2)
            }, Ui.lp(Ui.dp(this, 20), Ui.dp(this, 20)))
            r.addView(Ui.tv(this, s, 15f, Ui.fg, null, 1), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(this@MainActivity, 14) })
            if (recent) r.addView(Ui.icon(this, R.drawable.ic_close, Ui.fg3, size = 36, pad = 9, desc = "지우기") {
                Prefs.removeSearch(s)
                suggest("")
            })
            Ui.press(r, null, 0f)
            r.setOnClickListener { submitSearch(s) }
            suggestCol.addView(r)
        }
    }

    // ── 알림(토스트) ──
    private var lastSnack: View? = null

    /** 아래 알림 — action이 있으면 오른쪽에 누르는 글자 (예: 되돌리기) */
    fun snack(msg: String, emoji: String? = null, action: String? = null, onAction: (() -> Unit)? = null) {
        lastSnack?.let { root.removeView(it) }
        val box = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply {
            background = Ui.rect(0xF2191F28.toInt(), Ui.dp(this@MainActivity, 14).toFloat())
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 12))
            elevation = Ui.dp(this@MainActivity, 6).toFloat()
        }
        lastSnack = box
        if (emoji != null) box.addView(Ui.emo(this, emoji, 17f), Ui.lp(-2, -2).apply { marginEnd = Ui.dp(this@MainActivity, 8) })
        box.addView(Ui.tv(this, msg, 14f, Color.WHITE, Ui.semi(this), 2), Ui.lp(-2, -2, 1f))
        if (action != null && onAction != null) {
            box.addView(Ui.tv(this, action, 14f, 0xFF64A8FF.toInt(), Ui.semi(this)).apply {
                setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4))
                setOnClickListener {
                    onAction()
                    root.removeView(box)
                }
            })
        }
        // 떠 있는 작은 플레이어가 아래쪽에 있으면 그 위로
        val floatH = if (floatBox.visibility == View.VISIBLE && Prefs.miniY > 0.5f) floatBox.height + Ui.dp(this, 8) else 0
        val navH = if (watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL) 0 else Ui.dp(this, 57) + (if (miniWrap.visibility == View.VISIBLE) Ui.dp(this, 66) else 0) + floatH
        root.addView(box, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = insetBottom + navH + Ui.dp(this@MainActivity, 14)
            leftMargin = Ui.dp(this@MainActivity, 16)
            rightMargin = Ui.dp(this@MainActivity, 16)
        })
        box.alpha = 0f
        box.translationY = Ui.dp(this, 12).toFloat()
        box.animate().alpha(1f).translationY(0f).setDuration(180).start()
        main.postDelayed({
            box.animate().alpha(0f).setDuration(200).withEndAction {
                root.removeView(box)
                if (lastSnack === box) lastSnack = null
            }.start()
        }, if (action != null) 4500 else 2600)
    }

    // ── 웹 플레이어 전체 화면 ──
    fun showCustom(v: View, cb: WebChromeClient.CustomViewCallback?) {
        android.util.Log.i("tube-web", "fullscreen on ${webInst?.url()} land=${resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE}")
        hideCustom()
        custom = v
        customCb = cb
        root.addView(v, Ui.flp(-1, -1))
        v.setBackgroundColor(Color.BLACK)
        immersive(true)
    }

    fun hideCustom() {
        val v = custom ?: return
        android.util.Log.i("tube-web", "fullscreen off")
        root.removeView(v)
        custom = null
        customCb?.onCustomViewHidden()
        customCb = null
        immersive(false)
    }

    // ── 들어온 링크 ──
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** @return 무엇을 열었으면 true */
    private fun handleIntent(i: Intent?): Boolean {
        if (i == null) return false
        if (i.getStringExtra("open") == "subs_new") {
            i.removeExtra("open")
            openSubsNew()
            return true
        }
        if (i.getBooleanExtra("expand", false)) {
            i.removeExtra("expand")
            watch.syncFromPlayer(true)
            return Hub.peek()?.currentMediaItem != null
        }
        val text = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return false
        val url = Regex("https?://\\S+").find(text)?.value ?: text
        val id = Yt.idOf(url)
        if (id != null && (url.contains("youtu") || url.length == 11)) {
            val t = Uri.parse(url).getQueryParameter("t")?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
            openVideo(id, t * 1000, null)
            return true
        }
        val u = Uri.parse(url)
        if (Yt.isChannelUrl(url)) {
            showWeb()
            web.load("https://m.youtube.com" + (u.encodedPath ?: "/"))
            android.app.AlertDialog.Builder(this)
                .setTitle("📺 이 채널을 구독할까요?")
                .setMessage("로그인 없이 이 폰에만 저장해요. [구독] 탭에 새 영상이 모여요.")
                .setPositiveButton("구독") { _, _ -> subscribeChannel(url, "") }
                .setNegativeButton("보기만", null)
                .show()
            return true
        }
        if ((u.host ?: "").contains("youtube.com")) {
            showWeb()
            web.load("https://m.youtube.com" + (u.encodedPath ?: "/") + (u.encodedQuery?.let { "?$it" } ?: ""))
            return true
        }
        return false
    }

    // ── 생명 주기 ──
    override fun onStart() {
        super.onStart()
        started = true
        Hub.surfaceOn()
        Hub.screenStarted(this)
        watch.attach()
        AudioOut.notice = { msg, e -> runOnUiThread { if (started) snack(msg, e) } }
        updatePassenger()
        if (watch.mode == Watch.Mode.EXPANDED || watch.mode == Watch.Mode.FULL || isCar) Hub.upgradeToVideo()
        if (watch.mode == Watch.Mode.HIDDEN && Hub.peek()?.currentMediaItem != null) watch.syncFromPlayer(isCar)
        updateRouteChip()
        updateMini()
        tick()
        NewVideos.schedule(this)
        updateSubsBadge()
        if (Prefs.subs().isNotEmpty() && Yt.feedCached() == null) Yt.io.execute {
            try { Yt.feed(Prefs.subs()) } catch (_: Throwable) {}
            runOnUiThread { updateSubsBadge() }
        }
        if (tab == Tab.HOME && pagesHost.visibility == View.VISIBLE) homePage?.show()
        if (tab == Tab.SUBS) subsPage?.show()
        if (tab == Tab.ME) mePage?.show()
        updateOrientation()
        // 짝 앱 맞추기: 카튜브는 바로(보던 영상 이어 받기), 깃털 튜브는 첫 화면을 다 그린 뒤에
        main.removeCallbacks(peerSync)
        if (isCar || Brand.car) syncWithPeer() else main.postDelayed(peerSync, 1200)
        // 자동 업데이트 알림 (오토 화면에는 띄우지 않음)
        if (!isCar) AppUpdate.attach(this) { m, e, act, f -> if (started) snack(m, e, act, f) }
    }

    private val peerSync = Runnable { if (started) syncWithPeer() }

    // ── 깃털 튜브 ↔ 카튜브 ──
    private var syncToken = 0

    /** 짝 앱의 구독·기록·설정이 더 새것이면 받아 오고, 짝 앱에서 재생 중인 영상은 이어 받음 */
    private fun syncWithPeer() {
        val t = ++syncToken
        Yt.io.execute {
            val got = Sync.pull(this)
            val now = Sync.peerNow(this)
            runOnUiThread {
                if (!started || t != syncToken || isFinishing) return@runOnUiThread
                if (got) refreshAfterSync()
                if (now != null) takeOver(now)
            }
        }
    }

    private fun refreshAfterSync() {
        updateSubsBadge()
        watch.refreshSub()
        if (tab == Tab.HOME && pagesHost.visibility == View.VISIBLE) homePage?.show()
        if (tab == Tab.SUBS) subsPage?.show()
        if (tab == Tab.ME) mePage?.show()
    }

    /**
     * 카튜브: 오토 화면에서 열면 깃털 튜브에서 듣던(또는 15분 안에 멈춘) 영상을 그 자리부터
     * 깃털 튜브: 카튜브가 화면 없이 소리만 내는 중(출발해서 오토가 가림)이면 폰에서 이어 봄
     */
    private fun takeOver(now: Sync.Now) {
        val pl = Hub.peek()
        if (pl?.isPlaying == true) return
        val take = if (Brand.car) {
            val mineAgo = if (Hub.activeAt > 0) System.currentTimeMillis() - Hub.activeAt else Long.MAX_VALUE
            now.playing || (now.ago < 15 * 60_000L && now.ago < mineAgo)
        } else {
            now.playing && !now.screen
        }
        if (!take) return
        Yt.io.execute { Sync.peerPause(this) }
        openVideo(now.vid.id, now.pos, now.vid.takeIf { it.title.isNotEmpty() })
        snack("${Brand.peerName}에서 보던 영상을 이어서 틀어요", "🔁")
    }

    override fun onStop() {
        val wasPip = isInPictureInPictureMode
        started = false
        if (!isCar) AppUpdate.detach()
        watch.detach()
        Hub.surfaceOff()
        Hub.screenStopped(this)
        val p = Hub.peek()
        // 작은 화면(PIP)을 닫으면 멈춤, 그 밖에는 '화면 꺼도 재생' 설정·오토 연결에 따라
        if (wasPip || (!Prefs.bgPlay && !CarState.connected)) p?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        CarState.listeners.remove(onCar)
        controller?.let { MediaController.releaseFuture(it) }
        main.removeCallbacksAndMessages(null)
        webInst?.destroy()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isCar && watch.mode != Watch.Mode.HIDDEN && watch.mode != Watch.Mode.MINI && watch.isPlaying() && Hub.surfaces > 0) {
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            } catch (_: Exception) {
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        col.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        watch.pip(isInPictureInPictureMode)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val dark = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (dark != Ui.dark) {
            recreate()
            return
        }
        android.util.Log.i("tube-web", "config land=${newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE} tab=$tab custom=${custom != null}")
        if (!isInPictureInPictureMode) watch.onConfig()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            custom != null -> hideCustom()
            watch.closePanel() -> Unit
            watch.mode == Watch.Mode.FULL -> watch.exitFull()
            watch.mode == Watch.Mode.EXPANDED -> watch.collapse()
            topSearch.visibility == View.VISIBLE -> closeSearch()
            tab == Tab.SUBS || tab == Tab.ME || tab == Tab.SHORTS -> selectTab(Tab.HOME, false)
            webShown && web.view.canGoBack() -> web.view.goBack()
            webShown -> selectTab(Tab.HOME, false)
            Hub.peek()?.isPlaying == true -> moveTaskToBack(true)
            else -> super.onBackPressed()
        }
    }
}

private const val REQ_IMPORT = 41
private const val REQ_EXPORT = 42

/** 안드로이드 오토 화면의 카튜브 (주차 중 영상) — 넓은 화면 배치, 재생 중이면 바로 영상 (카튜브 판 설명서에만 있음) */
class CarActivity : MainActivity() {
    override val isCar: Boolean get() = true
}
