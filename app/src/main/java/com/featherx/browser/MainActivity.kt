package com.featherx.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * 깃털 브라우저 (안드로이드)
 * 대전제 1 빠르게: 앱 껍데기는 안드로이드 기본 부품 + androidx.webkit(웹 엔진 기능)만, 광고·추적 차단, 뒤로 가기 캐시, 누르는 순간 미리 불러오기
 * 대전제 2 가볍게: 깨어 있는 탭은 최대 3개, 안 보는 탭은 잠재움(웹뷰 해제), 방패 표는 메모리 매핑, 목록 갱신은 따로 떨어진 프로세스에서
 */
class MainActivity : Activity() {
    internal lateinit var prefs: Prefs
    internal lateinit var pages: InternalPages
    internal val history by lazy { HistoryDb(applicationContext) }
    @Volatile internal var shield: ShieldSet? = null
    /** 요청마다 읽으므로 설정을 바꿀 때만 새로 만듦 */
    @Volatile internal var shieldOpts = ShieldSet.Opts(true, false, false)

    // ── 데이터 절약 ──
    /** 지금 쓰는 망이 요금제 데이터(모바일 데이터·핫스팟)인지 — '모바일 데이터에서만'일 때만 지켜봄 */
    @Volatile internal var metered = false
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null
    internal val saverOn: Boolean get() = when (prefs.saver) { "on" -> true; "metered" -> metered; else -> false }
    internal val io = Executors.newSingleThreadExecutor()
    /** 검색어 추천만 — 사람이 기다리는 일이라 느린 받기(아이콘·DNS·업데이트) 뒤에 줄 서지 않게 */
    internal val net = Executors.newSingleThreadExecutor()
    /** 기다리지 않아도 되는 인터넷 일 (큰 아이콘 받기·DNS 미리 찾기) */
    internal val bg = Executors.newSingleThreadExecutor { r -> Thread(r, "feather-bg").apply { priority = Thread.NORM_PRIORITY - 1 } }
    internal val ui = Handler(Looper.getMainLooper())
    internal lateinit var ntp: Ntp
    internal lateinit var bookmarks: Bookmarks
    internal lateinit var reading: Bookmarks
    internal var ntpUndo: Pair<Ntp.Tile, Int>? = null
    /** 사용자가 가린 요소 (사이트 → 선택자) */
    internal val hidden = HashMap<String, MutableList<String>>()

    internal val tabs = ArrayList<Tab>()
    internal var active: Tab? = null
    private var nextId = 1
    internal val closed = ArrayList<ClosedTab>()

    private lateinit var root: LinearLayout
    internal lateinit var slotTop: FrameLayout
    internal lateinit var slotBottom: FrameLayout
    internal lateinit var content: FrameLayout
    internal lateinit var holder: FrameLayout
    internal lateinit var overlay: FrameLayout
    internal lateinit var bar: Bar
    private lateinit var progress: ProgressBar
    private lateinit var pull: ProgressBar
    private lateinit var scrollBtns: View
    internal lateinit var suggestBox: ScrollView
    internal lateinit var suggestList: LinearLayout
    private lateinit var tabsPanel: View
    private lateinit var tabsList: LinearLayout
    private lateinit var findBar: View
    private lateinit var findText: EditText
    private lateinit var findCount: TextView
    internal val urlBar get() = bar.url

    internal var fontRegular: Typeface? = null
    internal var fontSemi: Typeface? = null
    internal var customView: View? = null
    internal var customCallback: android.webkit.WebChromeClient.CustomViewCallback? = null
    internal var fileCallback: ValueCallback<Array<Uri>>? = null
    internal var permissionDone: ((Boolean) -> Unit)? = null
    internal var defaultUa = ""
    private var suggestRun: Runnable? = null
    private var shieldStamp = 0L
    /** 마지막으로 읽은 기기 표의 도장 (매주·매일 중 늦은 것) */
    private var shieldSeen = 0L
    internal var locked = false
    /** 앱 전체 잠금 중 */
    internal var appLocked = false
    private var leftAt = 0L
    /** 웹 엔진이 준비됨 (그 전에는 탭·세션을 건드리지 않음) */
    private var webReady = false
    private var pendingIntent: Intent? = null
    private var inPip = false
    internal val speaker by lazy { Speaker(this) }

    // ── 시작 ─────────────────────────────────────────
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Crash.install(this) // 꺼지기 직전 오류 내용을 남김 (다음에 켤 때 알림)
        prefs = Prefs(this)
        shieldOpts = prefs.shieldOpts()
        pages = InternalPages(assets, filesDir)
        ntp = Ntp.parse(readFile("ntp.json"))
        bookmarks = Bookmarks.parse(readFile("bookmarks.json"))
        reading = Bookmarks.parse(readFile("reading.json"))
        loadHidden()
        setContentView(R.layout.activity_main)
        bindViews()
        loadFonts()
        setupInsets()
        Consent.init(assets)
        // 방패 표는 파일을 메모리 매핑만 하므로 바로 (첫 페이지부터 막음)
        shieldSeen = ShieldJob.changedAt(this)
        shield = ShieldSet.load(assets, filesDir).also { shieldStamp = it.stamp; LinkClean.rules = it.links }
        // 첫 탭에 넣을 스크립트(스크립트릿 150KB·동의창 감지기)는 웹 엔진이 뜨는 동안 뒤에서 미리 읽음
        val first = shield
        io.execute { first?.script; Consent.detector; history.prune() }
        // 지난번에 비정상 종료됐으면 한 번 알림 (내용은 메뉴 › 🩺 오류 기록 복사)
        if (savedInstanceState == null) io.execute {
            if (try { Crash.collect(this) } catch (_: Exception) { false }) ui.post {
                if (!isFinishing) Toast.makeText(this, "지난번 깃털이 갑자기 꺼졌어요 — 메뉴 › 🩺 오류 기록 복사로 보내 주면 원인을 찾을 수 있어요", Toast.LENGTH_LONG).show()
            }
        }
        ShieldJob.schedule(this, prefs.autoUpdate)
        ShieldJob.scheduleDaily(this, prefs.autoUpdate)
        Updater.schedule(this)
        if (prefs.appLock && savedInstanceState == null) appLocked = true
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!prefs.appLock)
        // 오래 떠나 있었으면 지난 탭을 열기 전에 지움
        val fired = savedInstanceState == null && fireDue()
        if (fired) fireNow(prefs.clearWhat, quiet = true)
        // 웹 엔진은 화면을 멈추지 않고 뒤에서 띄움 → 준비되면 탭을 엶 (첫 화면이 빨리 뜸)
        Wk.startUp(this) {
            webReady = true
            defaultUa = try { WebSettings.getDefaultUserAgent(this) } catch (_: Exception) { "" }
            if (savedInstanceState == null) Wk.dropSecret() // 지난번 비밀 탭의 흔적
            Wk.gpcHeader(prefs.gpc)
            if (prefs.saver != "off") { watchNetwork(); Wk.saveDataHeader(saverOn) }
            Wk.quicHints()
            if (!(fired && "tabs" in prefs.clearWhat)) restoreSession(savedInstanceState)
            handleIntent(pendingIntent ?: intent, cold = true)
            pendingIntent = null
            if (tabs.isEmpty()) openTab(Urls.NEWTAB)
            autoCloseOld()
            if (appLocked) Secret.lockApp(this) else Updater.checkOnStart(this)
        }
        ui.postDelayed(sleeper, 60_000)
    }

    private fun bindViews() {
        root = findViewById(R.id.root)
        slotTop = findViewById(R.id.slot_top)
        slotBottom = findViewById(R.id.slot_bottom)
        content = findViewById(R.id.content)
        holder = findViewById(R.id.web_holder)
        overlay = findViewById(R.id.overlay)
        progress = findViewById(R.id.progress)
        pull = findViewById(R.id.pull)
        scrollBtns = findViewById(R.id.scroll_btns)
        suggestBox = findViewById(R.id.suggest)
        suggestList = findViewById(R.id.suggest_list)
        tabsPanel = findViewById(R.id.tabs_panel)
        tabsList = findViewById(R.id.tabs_list)
        findBar = findViewById(R.id.find_bar)
        findText = findViewById(R.id.find_text)
        findCount = findViewById(R.id.find_count)
        bar = Bar(this)
        bar.bind()
        placeBar()

        bar.back.setOnClickListener { onBack(fromButton = true) }
        bar.tabs.setOnClickListener { showTabs() }
        bar.menu.setOnClickListener { Menu.show(this) }
        bar.reload.setOnClickListener {
            val v = active?.view ?: return@setOnClickListener
            if (active?.loading == true) v.stopLoading() else v.reload()
        }
        bar.site.setOnClickListener { showSiteInfo() }
        findViewById<View>(R.id.btn_top).setOnClickListener { active?.view?.let { it.pageUp(true); bar.show() } }
        findViewById<View>(R.id.btn_bottom).setOnClickListener { active?.view?.pageDown(true) }

        urlBar.setOnFocusChangeListener { _, focused ->
            val t = active
            if (focused) {
                bar.show()
                urlBar.setText(t?.let { Urls.editable(it.url) } ?: "")
                urlBar.selectAll()
                showSuggest("")
                Suggest.warm(this)
            } else {
                suggestBox.visibility = View.GONE
                updateUrlBar()
                Suggest.dropPrerenderLater(this)
            }
        }
        urlBar.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!urlBar.hasFocus()) return
                suggestRun?.let { ui.removeCallbacks(it) }
                val q = s?.toString() ?: ""
                suggestRun = Runnable { showSuggest(q) }.also { ui.postDelayed(it, 60) }
            }
        })
        urlBar.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                submitUrl(urlBar.text.toString())
                true
            } else false
        }

        findViewById<View>(R.id.tabs_new).setOnClickListener { hideTabs(); openTab(Urls.NEWTAB) }
        findViewById<View>(R.id.tabs_close_all).setOnClickListener {
            AlertDialog.Builder(this).setMessage("탭 ${tabs.size}개를 모두 닫을까요?")
                .setPositiveButton("모두 닫기") { _, _ -> closeAll() }
                .setNegativeButton("취소", null).show()
        }

        findText.setOnEditorActionListener { _, _, _ -> active?.view?.findNext(true); hideKeyboard(); true }
        findText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = active?.view ?: return
                val q = s?.toString() ?: ""
                if (q.isEmpty()) { v.clearMatches(); findCount.text = "" } else v.findAllAsync(q)
            }
        })
        findViewById<View>(R.id.find_prev).setOnClickListener { active?.view?.findNext(false) }
        findViewById<View>(R.id.find_next).setOnClickListener { active?.view?.findNext(true) }
        findViewById<View>(R.id.find_close).setOnClickListener { closeFind() }
    }

    /** 막대 놓기 (위·아래·겹쳐 띄우기) — 목록들이 막대에 가리지 않게 아래 여백도 맞춤 */
    internal fun placeBar() {
        bar.place()
        val pad = if (bar.overlay) dp(60) else dp(12)
        suggestList.setPadding(suggestList.paddingLeft, suggestList.paddingTop, suggestList.paddingRight, pad)
        tabsList.setPadding(tabsList.paddingLeft, tabsList.paddingTop, tabsList.paddingRight, pad + dp(4))
        (scrollBtns.layoutParams as FrameLayout.LayoutParams).bottomMargin = if (bar.overlay) dp(30) else 0
        active?.let { bar.tint(it.secret) }
    }

    private fun loadFonts() {
        try {
            fontRegular = Typeface.createFromAsset(assets, "fonts/pretendard-regular.ttf")
            fontSemi = Typeface.createFromAsset(assets, "fonts/pretendard-semibold.ttf")
        } catch (_: Exception) {
        }
        urlBar.typeface = fontRegular
        findText.typeface = fontRegular
        bar.tabCount.typeface = fontSemi
        bar.siteCount.typeface = fontSemi
        findViewById<TextView>(R.id.tabs_title).typeface = fontSemi
        findViewById<TextView>(R.id.tabs_new).typeface = fontSemi
        findViewById<TextView>(R.id.tabs_close_all).typeface = fontRegular
    }

    /** 화면 가장자리까지 쓰기 (안드로이드 15) — 상태 표시줄·내비게이션 바·키보드만큼 띄움 */
    private fun setupInsets() {
        if (Build.VERSION.SDK_INT < 30) return
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = ins.getInsets(WindowInsets.Type.ime())
            val status = if (statusHidden) 0 else bars.top
            v.setPadding(bars.left, status, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsets.CONSUMED
        }
    }

    private var statusHidden = false

    /** 스크롤하며 막대를 숨기면 상태 표시줄도 숨김 (설정) */
    internal fun statusBarFollow(hide: Boolean) {
        if (!prefs.hideStatus || Build.VERSION.SDK_INT < 30 || customView != null) return
        if (hide == statusHidden) return
        statusHidden = hide
        window.insetsController?.let {
            if (hide) {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.statusBars())
            } else it.show(WindowInsets.Type.statusBars())
        }
        root.requestApplyInsets()
    }

    /** 방패 표 불러오기 (APK 것 또는 기기에서 새로 만든 것) */
    internal fun loadShield() {
        val s = ShieldSet.load(assets, filesDir)
        shield = s
        shieldStamp = s.stamp
        LinkClean.rules = s.links
        s.script // 뒤 스레드에서 미리 읽어 둠
        ui.post { tabs.forEach { Inject.apply(this, it) } }
    }

    /** 기기에서 목록을 새로 만들었으면 다시 불러옴 */
    internal fun checkShieldUpdate() {
        io.execute {
            val st = ShieldJob.changedAt(this)
            if (st > shieldSeen) { shieldSeen = st; loadShield() }
        }
    }

    // ── 탭 ──────────────────────────────────────────
    internal fun newTab(url: String): Tab {
        val t = Tab(nextId++)
        t.url = url
        t.title = if (Urls.isInternal(url)) "새 탭" else (Urls.hostOf(url)?.removePrefix("www.") ?: url)
        return t
    }

    /** 새 탭 열기 — 뒤에서 여는 탭은 웹뷰를 만들지 않고 잠든 채로 둠 (눌러야 불러옴) */
    internal fun openTab(url: String, background: Boolean = false, parent: Tab? = null, fromApp: Boolean = false, secret: Boolean = parent?.secret == true): Tab {
        val t = newTab(url)
        t.fromApp = fromApp
        t.secret = secret
        t.parentId = parent?.id ?: 0
        val at = parent?.let { p -> tabs.indexOf(p).let { if (it < 0) tabs.size else it + 1 } } ?: tabs.size
        tabs.add(at.coerceIn(0, tabs.size), t)
        if (background) {
            t.lastUsed = SystemClock.uptimeMillis()
            toast("뒤에서 열 탭: ${t.title}")
            updateTabCount()
        } else {
            activate(t)
        }
        return t
    }

    /** 비밀 탭 — 이 폰 웹 엔진이 따로 떨어진 저장소를 지원할 때만 */
    internal fun openSecretTab(url: String = Urls.NEWTAB, background: Boolean = false) {
        if (!Wk.profiles) {
            AlertDialog.Builder(this).setTitle("비밀 탭")
                .setMessage("이 폰의 웹 엔진(Android System WebView)이 오래돼 비밀 탭의 쿠키를 따로 두지 못함 — Play 스토어에서 'Android System WebView'를 업데이트하면 쓸 수 있음")
                .setPositiveButton("확인", null).show()
            return
        }
        if (tabs.none { it.secret }) { Wk.gpcHeader(prefs.gpc, Wk.SECRET); if (saverOn) Wk.saveDataHeader(true, Wk.SECRET) }
        openTab(url, background = background, secret = true)
    }

    internal fun activate(t: Tab) {
        val prev = active
        if (prev === t && t.view?.parent != null) return
        if (t.secret && locked) {
            Secret.unlock(this) { activate(t) }
            return
        }
        prev?.let { p ->
            p.lastUsed = SystemClock.uptimeMillis()
            p.view?.let { v -> v.onPause(); holder.removeView(v); priority(v, false) }
        }
        active = t
        Crash.host = if (t.secret) null else t.pageHost
        t.lastUsed = SystemClock.uptimeMillis()
        t.seenAt = System.currentTimeMillis()
        if (t.view == null) wake(t)
        t.view?.let { v ->
            (v.parent as? ViewGroup)?.removeView(v)
            holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            v.onResume()
            priority(v, true)
        }
        if (t.secret) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        bar.tint(t.secret)
        bar.show()
        closeFind()
        updateUi()
        trimLive()
    }

    /** 보이는 탭은 웹 엔진 우선순위를 높이고, 뒤 탭은 낮춤 (메모리가 모자라면 뒤 탭부터 정리됨) */
    private fun priority(v: WebView, front: Boolean) {
        try {
            v.setRendererPriorityPolicy(if (front) WebView.RENDERER_PRIORITY_IMPORTANT else WebView.RENDERER_PRIORITY_WAIVED, true)
        } catch (_: Exception) {
        }
    }

    /** 잠든 탭 깨우기 — 저장해 둔 기록이 있으면 그 자리부터 */
    private fun wake(t: Tab) {
        val v = makeView(t)
        t.view = v
        val st = t.state
        t.state = null
        if (st != null && v.restoreState(st) != null && v.url != null) return
        load(t, t.url.ifEmpty { Urls.NEWTAB })
    }

    /** 탭 잠재우기 — 웹뷰를 없애 메모리를 돌려줌 (주소·뒤로 가기 기록은 남김) */
    internal fun sleep(t: Tab) {
        val v = t.view ?: return
        if (t === active) return
        if (t.mediaPlaying && prefs.bgPlay) return
        // 로그인 팝업과 그 팝업을 연 탭은 함께 살려 둠 — 인증번호를 보러 다른 앱에 다녀와도 로그인 결과(window.opener)가 이어지게
        if (pairedPopup(t)) return
        t.state = Wk.saveState(v)
        destroyView(t)
        t.loading = false
    }

    /** 살아 있는 팝업을 열어 둔 탭이거나, 여는 탭이 살아 있는 팝업인지 */
    internal fun pairedPopup(t: Tab): Boolean =
        tabs.any { it.openerId == t.id && it.live } || (t.openerId != 0 && tabs.any { it.id == t.openerId && it.live })

    /** 창 띄우기 — 화면이 이미 닫히는 중이면 띄우지 않음 (null) */
    internal fun showSafe(b: android.app.AlertDialog.Builder): android.app.AlertDialog? {
        if (isFinishing || isDestroyed) return null
        return try { b.show() } catch (_: WindowManager.BadTokenException) { null } catch (_: IllegalStateException) { null }
    }

    private fun destroyView(t: Tab) {
        val v = t.view ?: return
        closePort(t)
        t.scripts.clear()
        v.stopLoading()
        (v.parent as? ViewGroup)?.removeView(v)
        v.destroy()
        t.view = null
    }

    /** 깨어 있는 탭은 지금 탭 포함 최대 3개 */
    private fun trimLive(max: Int = MAX_LIVE) {
        val live = tabs.filter { it.live && it !== active }.sortedByDescending { it.lastUsed }
        live.drop(maxOf(0, max - 1)).forEach { sleep(it) }
    }

    /** 1분마다: 설정한 시간 동안 안 본 탭 잠재우기 · 새 방패 표 확인 */
    private val sleeper = object : Runnable {
        override fun run() {
            val min = prefs.sleepMin
            if (min > 0) {
                val cut = SystemClock.uptimeMillis() - min * 60_000L
                tabs.filter { it.live && it !== active && it.lastUsed < cut }.forEach { sleep(it) }
            }
            ui.postDelayed(this, 60_000)
        }
    }

    /** 오래된 탭 자동 닫기 (설정한 날 동안 안 본 탭) */
    private fun autoCloseOld() {
        val days = prefs.autoCloseDays
        if (days <= 0) return
        val cut = System.currentTimeMillis() - days * 86_400_000L
        val old = tabs.filter { it !== active && !it.pinned && it.seenAt < cut }
        if (old.isEmpty()) return
        old.forEach { tabs.remove(it); destroyView(it) }
        updateTabCount()
        toast("${days}일 넘게 안 본 탭 ${old.size}개를 닫음")
    }

    internal fun closeTab(t: Tab, backToApp: Boolean = false) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        tabs.removeAt(i)
        if (!t.secret && (Urls.isHttp(t.url) || Urls.internalPage(t.url) !in setOf("", "newtab"))) {
            val st = t.view?.let { Wk.saveState(it) } ?: t.state
            closed.add(0, ClosedTab(t.url, t.title, st, i))
            while (closed.size > 10) closed.removeAt(closed.size - 1)
        }
        val host = Urls.hostOf(t.url)
        destroyView(t)
        if (t.secret && tabs.none { it.secret }) {
            locked = false
            Wk.dropSecret()
        }
        host?.let { forgetSite(it) }
        if (active === t) {
            active = null
            if (backToApp) {
                if (tabs.isEmpty()) openTab(Urls.NEWTAB, background = true)
                tabs.lastOrNull()?.let { nt -> activate(nt) }
                moveTaskToBack(true)
                return
            }
            val next = tabs.firstOrNull { it.id == t.parentId } ?: tabs.getOrNull(minOf(i, tabs.size - 1))
            if (next != null) activate(next) else openTab(Urls.NEWTAB)
        }
        updateTabCount()
        if (tabsPanel.visibility == View.VISIBLE) renderTabs()
    }

    /** 닫은 탭 다시 열기 (그 자리, 뒤로 가기 기록까지) */
    internal fun reopenClosed(c: ClosedTab? = closed.firstOrNull()) {
        c ?: return
        closed.remove(c)
        val t = newTab(c.url)
        t.title = c.title
        t.state = c.state
        tabs.add(c.index.coerceIn(0, tabs.size), t)
        hideTabs()
        activate(t)
    }

    /** '탭을 닫으면 쿠키 지우기' 사이트 — 그 사이트 탭이 하나도 안 남으면 지움 */
    private fun forgetSite(host: String) {
        val site = Urls.site(host)
        if (site !in prefs.forget) return
        if (tabs.any { Urls.hostOf(it.url)?.let { h -> Urls.site(h) == site } == true }) return
        Sites.forget(site)
    }

    private fun closeAll() {
        tabs.toList().forEach { t -> destroyView(t) }
        val hadSecret = tabs.any { it.secret }
        tabs.clear()
        active = null
        if (hadSecret) { locked = false; Wk.dropSecret() }
        hideTabs()
        openTab(Urls.NEWTAB)
    }

    internal fun switchTab(delta: Int) {
        val t = active ?: return
        val i = tabs.indexOf(t)
        val n = tabs.getOrNull((i + delta).coerceIn(0, tabs.size - 1)) ?: return
        if (n !== t) activate(n)
    }

    internal fun tabOf(v: WebView?): Tab? = tabs.firstOrNull { it.view === v }

    // ── 웹뷰 ────────────────────────────────────────
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    internal fun makeView(t: Tab): WebView {
        val v = FWebView(this)
        if (t.secret && !Wk.useSecret(v)) t.secret = false // 프로필이 안 되면 일반 탭으로
        v.setBackgroundColor(getColor(R.color.page))
        val s = v.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.mediaPlaybackRequiresUserGesture = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(true)
        s.offscreenPreRaster = false
        s.safeBrowsingEnabled = prefs.safeBrowsing
        s.textZoom = prefs.textZoom
        s.userAgentString = if (t.desktop) desktopUa() else null
        if (t.secret) s.cacheMode = WebSettings.LOAD_DEFAULT
        Wk.backForwardCache(s)
        // 패스키(WebAuthn)는 켜지 않음 — 아무 사이트용(브라우저 모드)은 비밀번호 관리자가 승인한 브라우저만 가능해 깃털에선 동작하지 않고, 로그인 화면에서 앱이 꺼질 위험만 있음
        applySaverTo(t, v)
        applyDark(v)
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, !prefs.block3pCookies)
        t.world = Wk.world(v)
        v.webViewClient = WebClient(this, t)
        v.webChromeClient = ChromeClient(this, t)
        v.setDownloadListener { url, ua, cd, mime, _ -> Downloads.start(this, url, ua, cd, mime) }
        v.setFindListener { cur, total, done -> if (done || total > 0) findCount.text = if (total == 0) "0/0" else "${cur + 1}/$total" }
        v.setOnLongClickListener { LinkMenu.show(this, v) }
        v.setOnScrollChangeListener { _, _, y, _, oy ->
            if (t !== active) return@setOnScrollChangeListener
            bar.onScroll(y - oy, y <= 0, !v.canScrollVertically(1))
            scrollButtons(y)
        }
        Pull.attach(this, t, v, pull)
        // 재생 상태 알림 통로는 늘 열어 둠 — 설정을 켜자마자 지금 페이지에도 적용되게 (보내는 쪽은 Inject.BG_PLAY)
        Wk.addListener(v, "fbMedia", setOf("*")) { d, _, _ ->
            t.mediaPlaying = d == "1"
            // 화면이 꺼진 채 재생이 멈추면(알림의 멈춤 등) 웹 엔진에도 원래대로 '가려짐'을 알려 배터리를 아낌
            if (!t.mediaPlaying && !shown) (t.view as? FWebView)?.keepAlive = false
        }
        val iso = t.world != null
        if (!Wk.addListenerIn(v, Consent.NAME, setOf("*"), t.world) { d, o, main, reply -> Consent.onMessage(this, t, v, d, o, main, reply, iso) } && iso) {
            t.world = null // 깃털 공간에 통로를 못 열면 페이지 공간에서
            Wk.addListenerIn(v, Consent.NAME, setOf("*"), null) { d, o, main, reply -> Consent.onMessage(this, t, v, d, o, main, reply, false) }
        }
        Wk.onPaint(v) { ms -> if (ms in 1..60_000 && !t.internal) prefs.addLcp(ms) }
        v.setWebViewRenderProcessClient(mainExecutor, Hang(this, t))
        Inject.apply(this, t, v) // t.view는 아직 비어 있음 → 웹뷰를 직접 넘김
        return v
    }

    private var scrollHide: Runnable? = null

    /** 맨 위·맨 아래로 버튼 — 긴 페이지를 스크롤할 때만 잠깐 */
    private fun scrollButtons(y: Int) {
        if (!prefs.scrollButtons) return
        val v = active?.view ?: return
        if (v.contentHeight * v.scale < v.height * 3) return
        scrollBtns.visibility = View.VISIBLE
        findViewById<View>(R.id.btn_top).visibility = if (y > v.height) View.VISIBLE else View.INVISIBLE
        scrollHide?.let { ui.removeCallbacks(it) }
        scrollHide = Runnable { scrollBtns.visibility = View.GONE }.also { ui.postDelayed(it, 1800) }
    }

    /** PC 버전 보기 — 데스크톱 크롬과 같은 형식이되 웹뷰 표시(wv)는 그대로 둠 (구글 탐지를 속이지 않음) */
    internal fun desktopUa(): String {
        val chrome = Regex("Chrome/([0-9.]+)").find(defaultUa)?.groupValues?.get(1) ?: "140.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64; wv) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
    }

    internal fun applyDark(v: WebView) {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= 33) {
            v.settings.isAlgorithmicDarkeningAllowed = prefs.webDark
        } else {
            @Suppress("DEPRECATION")
            v.settings.forceDark = if (night && prefs.webDark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
        }
    }

    /** 사이트별 설정을 다음 페이지에 맞춤 (스크립트 끄기·항상 PC 버전·글자 크기) */
    internal fun siteSettings(t: Tab, url: String) {
        val v = t.view ?: return
        val host = Urls.hostOf(url) ?: return
        val site = Urls.site(host)
        val js = site !in prefs.jsOff
        if (v.settings.javaScriptEnabled != js) v.settings.javaScriptEnabled = js
        val desk = t.desktop || site in prefs.desktopSites
        val ua = if (desk) desktopUa() else null
        if (v.settings.userAgentString != (ua ?: defaultUa)) v.settings.userAgentString = ua
        val z = prefs.zoomFor(host)
        if (v.settings.textZoom != z) v.settings.textZoom = z
        thirdPartyCookies(t, url)
    }

    /** 제3자 쿠키 — 막기가 켜져 있어도 로그인·결제 창과 허용한 사이트에서는 받음 */
    internal fun thirdPartyCookies(t: Tab, url: String) {
        val v = t.view ?: return
        val host = Urls.hostOf(url)
        val allow = !prefs.block3pCookies || (host != null && (Sites.ssoHost(host) || Urls.site(host) in prefs.cookieOk))
        try {
            val cm = CookieManager.getInstance()
            if (cm.acceptThirdPartyCookies(v) != allow) cm.setAcceptThirdPartyCookies(v, allow)
        } catch (_: Exception) {
        }
    }

    /** 주소 열기 — 추적 꼬리표 지우기, HTTPS로 올리기, 구글 메일·캘린더는 앱으로, 나머지는 이 탭에서 */
    internal fun go(t: Tab, raw: String, typed: Boolean = false) {
        var url = if (prefs.linkClean) LinkClean.clean(raw) else raw
        url = upgrade(t, url)
        if (routeGoogle(t, url)) return
        if (!Urls.isHttp(url) && !Urls.isInternal(url)) {
            External.openScheme(this, url, true) { fb -> go(t, fb) }
            return
        }
        if (dangerous(t, url)) url = Urls.warnUrl(url)
        t.typedNext = typed
        if (t.view == null) {
            t.url = url
            if (t === active) wake(t) else return
        } else load(t, url)
    }

    /** 피싱·악성 사이트 목록에 있고, 이 탭에서 열기로 하지 않은 곳 */
    internal fun dangerous(t: Tab, url: String): Boolean {
        if (!prefs.badSites || !Urls.isHttp(url)) return false
        val host = Urls.hostOf(url) ?: return false
        return host !in t.badOk && shield?.dangerous(host) == true
    }

    /** 경고 화면에서 '돌아가기' — 위험한 주소의 기록은 건너뜀 */
    internal fun leaveWarn(t: Tab) {
        val v = t.view ?: return
        val list = v.copyBackForwardList()
        for (i in list.currentIndex - 1 downTo 0) {
            val u = list.getItemAtIndex(i)?.url ?: continue
            if (Urls.internalPage(u) == "warn" || dangerous(t, u)) continue
            v.goBackOrForward(i - list.currentIndex)
            return
        }
        if (t.fromApp) closeTab(t, backToApp = true) else load(t, Urls.NEWTAB)
    }

    /** http:// 주소를 https://로 (안 되는 사이트는 기억해 두고 http로) */
    internal fun upgrade(t: Tab, url: String): String {
        if (!prefs.httpsUp || !url.startsWith("http://", ignoreCase = true)) return url
        val host = Urls.hostOf(url) ?: return url
        if (!Https.upgradable(host) || host in prefs.httpOk) return url
        t.upgradedHost = host
        t.upgradedAt = SystemClock.uptimeMillis()
        return "https://" + url.substring(7)
    }

    /** HTTPS로 못 열었으면 http로 다시 (그 사이트는 기억) */
    internal fun httpsFailed(t: Tab, url: String): Boolean {
        val host = Urls.hostOf(url) ?: return false
        if (t.upgradedHost != host || !url.startsWith("https://")) return false
        t.upgradedHost = null
        prefs.httpOk = prefs.httpOk + host
        t.view?.loadUrl("http://" + url.substring(8))
        return true
    }

    private fun load(t: Tab, url: String) {
        t.url = url
        if (Urls.isInternal(url)) {
            t.internal = true
            t.pageHost = null
        } else siteSettings(t, url)
        t.view?.loadUrl(url)
        if (t === active) updateUrlBar()
    }

    /** Gmail·캘린더 주소는 앱으로 (웹뷰에서는 구글이 로그인을 막음) */
    internal fun routeGoogle(t: Tab?, url: String): Boolean {
        if (GoogleRoute.classify(url) != GoogleNav.SERVICE) return false
        val done = when (Urls.hostOf(url)) {
            "mail.google.com" -> { openMail(); true }
            "calendar.google.com" -> External.openCalendar(this) || External.openCustomTab(this, url, getColor(R.color.bar))
            else -> External.openCustomTab(this, url, getColor(R.color.bar))
        }
        // 팝업으로 막 열린 빈 탭이었다면 닫음
        if (done && t != null && t.parentId != 0 && t.view?.url == null) closeTab(t)
        return done
    }

    /** 회사 메일 — Gmail 앱(계정 전환은 앱에서), 없으면 크롬 화면(맞춤 탭) */
    internal fun openMail() {
        if (prefs.gmailApp && External.openGmail(this)) return
        if (!External.openCustomTab(this, prefs.mailUrl, getColor(R.color.bar))) toast("메일을 열 브라우저를 찾지 못함")
    }

    /** 구글이 깃털 안 로그인을 막음 → 크롬 화면에서 이어서 열지 묻기 (한 번만) */
    internal fun googleBlocked(t: Tab) {
        if (t.googleWarned || isFinishing) return
        t.googleWarned = true
        val third = t.googleKind == GoogleNav.THIRD_PARTY_OAUTH
        val target = if (third) t.googleFrom?.takeIf { Urls.isHttp(it) && !isGoogleHost(it) } else null
        val url = target ?: t.googleUrl ?: GoogleRoute.blockedContinue(t.url) ?: t.url
        val msg = if (third) "이 사이트의 구글 로그인을 구글이 깃털에서 막아 연결하지 못함 — 크롬 화면에서 이어서 열까요?"
        else "구글이 깃털 안에서 하는 로그인을 막아 연결하지 못함 — 크롬 화면(맞춤 탭)에서 열까요?"
        AlertDialog.Builder(this).setTitle("구글 로그인").setMessage(msg)
            .setPositiveButton("크롬에서 열기") { _, _ ->
                External.openCustomTab(this, url, getColor(R.color.bar))
                t.view?.let { v -> if (v.canGoBack()) v.goBack() else closeTab(t) }
            }
            .setNegativeButton("취소", null).show()
    }

    private fun isGoogleHost(u: String) = Urls.hostOf(u)?.let { it == "google.com" || it.endsWith(".google.com") } == true

    // ── 뒤로 가기 (원치 않는 페이지 건너뛰기) ───────
    /** 뒤로·앞으로 간 직후 2.5초는 사용자가 누르지 않은 다른 사이트 이동을 막음 */
    internal fun markNav(t: Tab?) {
        t ?: return
        t.guardUntil = SystemClock.uptimeMillis() + 2500
        t.guardHost = null
    }

    /** 같은 주소가 겹친 기록(가로채기용으로 쌓은 것)은 건너뛰고 진짜 이전 페이지로 */
    private fun smartBack(t: Tab): Boolean {
        val v = t.view ?: return false
        val list = v.copyBackForwardList()
        val cur = list.currentIndex
        if (cur <= 0) return false
        val here = list.getItemAtIndex(cur)?.url?.substringBefore('#') ?: return false
        var i = cur - 1
        while (i > 0 && list.getItemAtIndex(i)?.url?.substringBefore('#') == here) i--
        markNav(t)
        v.goBackOrForward(i - cur)
        return true
    }

    // ── 내부 화면 통로 ──────────────────────────────
    internal fun closePort(t: Tab) {
        try {
            t.port?.close()
        } catch (_: Exception) {
        }
        t.port = null
    }

    internal fun send(t: Tab, o: JSONObject) {
        val p = t.port ?: return
        try {
            p.postMessage(android.webkit.WebMessage(o.toString()))
        } catch (_: Exception) {
        }
    }

    internal fun sendToPages(page: String, o: JSONObject) {
        tabs.filter { it.port != null && Urls.internalPage(it.url) == page }.forEach { send(it, o) }
    }

    // ── 화면 갱신 ───────────────────────────────────
    internal fun updateUi() {
        updateUrlBar()
        updateNav()
        updateTabCount()
        val t = active ?: return
        progress.visibility = if (t.loading && t.progress < 100) View.VISIBLE else View.GONE
        progress.progress = t.progress
        bar.showBlocked(t)
    }

    internal fun updateUrlBar() {
        val t = active ?: return
        if (!urlBar.hasFocus()) {
            // 같은 글자를 다시 넣으면 주소창을 매번 다시 재고 그림 (페이지를 여는 동안 여러 번 불림)
            val text = when {
                Offline.isOffline(this, t.url) -> "📥 저장본 · " + t.title
                prefs.fullUrl && Urls.isHttp(t.url) -> t.url
                else -> Urls.display(t.url)
            }
            if (!android.text.TextUtils.equals(urlBar.text, text)) urlBar.setText(text)
        }
        val icon = when {
            t.secret && (Urls.isInternal(t.url) || t.url.isEmpty()) -> R.drawable.ic_secret
            Urls.isInternal(t.url) || t.url.isEmpty() -> R.drawable.ic_search
            t.url.startsWith("https://") -> R.drawable.ic_lock
            else -> R.drawable.ic_info
        }
        setIcon(bar.site, icon)
        bar.site.contentDescription = if (t.blocked.get() > 0) "사이트 정보 · ${t.blocked.get()}개 막음" else "사이트 정보"
        bar.showBlocked(t)
        setIcon(bar.reload, if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh)
        bar.reload.contentDescription = if (t.loading) "멈춤" else "새로 고침"
        if (prefs.barButton == "bookmark") bar.custom.setImageResource(if (bookmarks.find(t.url) != null) R.drawable.ic_star_on else R.drawable.ic_star)
    }

    internal fun updateNav() {
        val v = active?.view
        bar.back.alpha = if (v?.canGoBack() == true || active?.fromApp == true || (active?.parentId ?: 0) != 0) 1f else 0.35f
        if (prefs.barButton == "forward") bar.custom.alpha = if (v?.canGoForward() == true) 1f else 0.35f
    }

    internal fun updateProgress(t: Tab) {
        if (t !== active) return
        progress.visibility = if (t.loading && t.progress < 100) View.VISIBLE else View.GONE
        progress.progress = t.progress
        bar.showBlocked(t)
        setIcon(bar.reload, if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh)
    }

    /** 아이콘이 바뀔 때만 넣음 — 진행률이 오를 때마다 같은 벡터 그림을 다시 만들고 그리지 않게 */
    private fun setIcon(v: android.widget.ImageView, res: Int) {
        if (v.tag == res) return
        v.tag = res
        v.setImageResource(res)
    }

    internal fun updateTabCount() {
        bar.tabCount.text = if (tabs.size > 99) ":D" else tabs.size.toString()
    }

    internal fun isTyping() = urlBar.hasFocus() || findBar.visibility == View.VISIBLE

    // ── 주소창 ──────────────────────────────────────
    internal fun submitUrl(text: String, engine: Engine? = null, template: String? = null) {
        val t = active ?: return
        val url = when {
            template != null -> template.replace("%s", Urls.encode(text.trim()))
            engine != null -> engine.searchUrl(text.trim())
            else -> Omnibox.resolve(text, prefs.engine, Engines.custom(prefs)) ?: return
        }
        urlBar.clearFocus()
        hideKeyboard()
        go(t, url, typed = true)
    }

    private fun showSuggest(q: String) {
        val text = q.trim()
        if (text.isEmpty()) {
            suggestList.removeAllViews()
            suggestBox.visibility = View.GONE
            return
        }
        suggestBox.visibility = View.VISIBLE
        val engine = prefs.engine
        val bm = bookmarks.items.filter { it.title.contains(text, true) || it.url.contains(text, true) }.take(3)
        val secret = active?.secret == true
        io.execute {
            val hist = try { history.suggest(text, 8) } catch (_: Exception) { emptyList() }
            ui.post {
                if (!urlBar.hasFocus() || urlBar.text.toString().trim() != text) return@post
                suggestList.removeAllViews()
                val target = Omnibox.resolve(text, engine, Engines.custom(prefs)) ?: return@post
                val kw = Omnibox.keyword(text, Engines.custom(prefs))
                val first = when {
                    kw != null -> "${kw.first}에서 '${kw.second}' 검색"
                    target.startsWith(engine.searchUrl("").substringBefore("?")) -> "${engine.label}에서 '$text' 검색"
                    else -> target
                }
                addSuggest("🔍", first, "", target)
                Suggest.engineChips(this, text)
                Suggest.preconnect(this, target)
                hist.firstOrNull()?.let { e ->
                    val top = e.url
                    val h = Urls.hostOf(top)?.removePrefix("www.") ?: return@let
                    if (!secret && text.length >= 2 && h.startsWith(text.lowercase())) Suggest.prefetchLater(this, top, text, strong = e.typed >= 2 || e.visits >= 5)
                }
                val seen = HashSet<String>()
                for (b in bm) if (seen.add(b.url)) addSuggest("⭐", b.title, b.url, b.url)
                for (h in hist) if (seen.add(h.url) && seen.size <= 9) addSuggest("🕘", h.title.ifEmpty { h.url }, h.url, h.url)
                if (prefs.suggest && !secret && kw == null && !text.contains("://")) Suggest.remote(this, text)
            }
        }
    }

    internal fun addSuggest(emoji: String, title: String, sub: String, url: String, at: Int = -1, onTap: (() -> Unit)? = null) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(10), dp(16), dp(10))
        row.background = getDrawable(selectable())
        val ic = TextView(this)
        ic.text = emoji
        ic.textSize = 16f
        ic.setPadding(0, 0, dp(14), 0)
        row.addView(ic)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this)
        t1.text = title
        t1.typeface = fontSemi
        t1.textSize = 15f
        t1.setTextColor(getColor(R.color.text))
        t1.isSingleLine = true
        t1.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(t1)
        if (sub.isNotEmpty()) {
            val t2 = TextView(this)
            t2.text = sub.removePrefix("https://")
            t2.typeface = fontRegular
            t2.textSize = 12.5f
            t2.setTextColor(getColor(R.color.text3))
            t2.isSingleLine = true
            t2.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            col.addView(t2)
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener {
            if (onTap != null) return@setOnClickListener onTap()
            val t = active ?: return@setOnClickListener
            urlBar.clearFocus()
            hideKeyboard()
            go(t, url, typed = true)
        }
        if (at >= 0) suggestList.addView(row, at.coerceAtMost(suggestList.childCount)) else suggestList.addView(row)
    }

    // ── 탭 목록 ─────────────────────────────────────
    private fun showTabs() {
        urlBar.clearFocus()
        hideKeyboard()
        Tabs.query = ""
        renderTabs()
        tabsPanel.visibility = View.VISIBLE
        tabsPanel.bringToFront()
        bar.view.bringToFront()
    }

    /** '모바일 데이터에서만'이면 망이 바뀌는 것을 지켜봄 (아니면 지켜보지 않아 시작 비용 없음) */
    internal fun watchNetwork() {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return
        if (prefs.saver != "metered") {
            netCb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }
            netCb = null
            return
        }
        if (netCb != null) return
        metered = try { cm.isActiveNetworkMetered } catch (_: Exception) { false }
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) {
                val m = !c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                ui.post { if (m != metered) { metered = m; applySaver() } }
            }
        }
        try { cm.registerDefaultNetworkCallback(cb); netCb = cb } catch (_: Exception) {}
    }

    /** 데이터 절약 켜고 끄기를 모든 탭에 (머리글·이미지·미리 불러오기) */
    internal fun applySaver() {
        val on = saverOn
        Wk.saveDataHeader(on)
        if (tabs.any { it.secret }) Wk.saveDataHeader(on, Wk.SECRET)
        for (t in tabs) t.view?.let { applySaverTo(t, it); Inject.apply(this, t) }
    }

    /** 탭 하나에: 데이터 절약이면 이미지를 받지 않음 (이 사이트만 '이미지 보기'를 누른 곳은 예외) */
    internal fun applySaverTo(t: Tab, v: WebView) {
        val on = saverOn
        val block = on && t.imagesSite != t.pageHost?.let { Urls.site(it) }
        if (v.settings.blockNetworkImage != block) v.settings.blockNetworkImage = block
        Wk.speculate(v.settings, prefs.speculate && !on)
    }

    /** 데이터 절약 중 이 사이트만 이미지 보기 */
    internal fun showImages(t: Tab) {
        val v = t.view ?: return
        t.imagesSite = t.pageHost?.let { Urls.site(it) }
        applySaverTo(t, v)
    }

    /** 탭 고정·풀기 — 고정한 탭은 목록 맨 위로 */
    internal fun togglePin(t: Tab) {
        t.pinned = !t.pinned
        if (t.pinned) {
            tabs.remove(t)
            tabs.add(tabs.count { it.pinned }, t)
        }
        toast(if (t.pinned) "탭을 고정함 — 밀어도 닫히지 않음" else "탭 고정을 풀었음")
        saveSession()
        if (tabsPanel.visibility == View.VISIBLE) renderTabs()
    }

    internal fun hideTabs() {
        tabsPanel.visibility = View.GONE
    }

    internal fun renderTabs() = Tabs.render(this, tabsList, findViewById(R.id.tabs_title))

    // ── 사이트 정보 ─────────────────────────────────
    internal fun showSiteInfo() {
        val t = active ?: return
        if (Urls.hostOf(t.url) == null || Urls.isInternal(t.url)) {
            urlBar.requestFocus()
            showKeyboard(urlBar)
            return
        }
        Sites.showInfo(this, t)
    }

    // ── 찾기 ────────────────────────────────────────
    internal fun openFind() {
        findBar.visibility = View.VISIBLE
        findText.setText("")
        findCount.text = ""
        findText.requestFocus()
        showKeyboard(findText)
    }

    private fun closeFind() {
        if (findBar.visibility != View.VISIBLE) return
        findBar.visibility = View.GONE
        active?.view?.clearMatches()
        hideKeyboard()
    }

    /** 막대 버튼·메뉴 공통 동작 */
    internal fun barAction(kind: String) {
        val t = active ?: return
        when (kind) {
            "home" -> go(t, Urls.NEWTAB)
            "newtab" -> openTab(Urls.NEWTAB)
            "secret" -> openSecretTab()
            "forward" -> t.view?.let { if (it.canGoForward()) { markNav(t); it.goForward() } }
            "reload" -> t.view?.reload()
            "bookmark" -> toggleBookmark(t)
            "share" -> share(t)
            "reader" -> Reader.open(this, t)
            "translate" -> Features.translate(this, t)
            "find" -> if (Urls.isHttp(t.url)) openFind()
        }
    }

    internal fun toggleBookmark(t: Tab) {
        if (!Urls.isHttp(t.url)) return
        val b = bookmarks.find(t.url)
        if (b != null) {
            bookmarks.remove(b.id)
            toast("즐겨찾기에서 뺌")
        } else {
            bookmarks.add(t.title, t.url)
            toast("즐겨찾기에 추가함")
        }
        saveBookmarks()
        updateUrlBar()
    }

    internal fun share(t: Tab) {
        val u = if (prefs.linkClean) LinkClean.clean(t.url) else t.url
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, u).putExtra(Intent.EXTRA_SUBJECT, t.title)
        startActivity(Intent.createChooser(i, "공유"))
    }

    internal fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        val v = t.view ?: return
        v.settings.userAgentString = if (t.desktop) desktopUa() else null
        v.settings.loadWithOverviewMode = true
        v.reload()
    }

    // ── 다른 앱에서 온 주소 ─────────────────────────
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!webReady) { pendingIntent = intent; return }
        handleIntent(intent, cold = false)
    }

    private fun handleIntent(i: Intent?, cold: Boolean) {
        if (i == null || (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (i.getBooleanExtra(EXTRA_SECRET, false)) {
            hideTabs()
            openSecretTab()
            return
        }
        val raw: String? = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf { Urls.isHttp(it) }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(android.app.SearchManager.QUERY)?.let { Omnibox.resolve(it, prefs.engine, Engines.custom(prefs)) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { txt ->
                Regex("https?://\\S+").find(txt)?.value ?: Omnibox.resolve(txt, prefs.engine, Engines.custom(prefs))
            }
            else -> null
        }
        if (raw == null) {
            if (i.getBooleanExtra(EXTRA_FOCUS, false)) {
                hideTabs()
                if (active?.url != Urls.NEWTAB || active?.secret == true) openTab(Urls.NEWTAB, secret = false)
                ui.post { urlBar.requestFocus(); showKeyboard(urlBar) }
            }
            return
        }
        val url = if (prefs.linkClean) LinkClean.clean(raw) else raw
        if (GoogleRoute.classify(url) == GoogleNav.SERVICE && routeGoogle(null, url)) return
        hideTabs()
        // 다른 앱이 연 주소: 뒤로 가기로 다 돌아가면 그 앱으로 (처음 켤 때 첫 화면이 비어 있으면 그 탭을 씀)
        val fromApp = i.action == Intent.ACTION_VIEW && !i.getBooleanExtra(EXTRA_SHORTCUT, false)
        openTab(url, fromApp = fromApp)
        if (cold) tabs.removeAll { it !== active && it.url == Urls.NEWTAB && !it.live }
        updateTabCount()
    }

    // ── 세션 (탭 기억) ──────────────────────────────
    private fun restoreSession(saved: Bundle?) {
        if (saved == null && prefs.startup != "restore") return
        val s = readFile("session.json") ?: return
        try {
            val o = JSONObject(s)
            val a = o.getJSONArray("tabs")
            val act = o.optInt("active", 0)
            for (k in 0 until a.length()) {
                val x = a.getJSONObject(k)
                val url = x.optString("url")
                if (!Urls.isHttp(url) && !Urls.isInternal(url)) continue
                val t = newTab(url)
                t.title = x.optString("title").ifEmpty { t.title }
                t.desktop = x.optBoolean("desktop")
                t.pinned = x.optBoolean("pinned")
                t.seenAt = x.optLong("seen", System.currentTimeMillis())
                tabs.add(t)
            }
            val idx = act.coerceIn(0, maxOf(0, tabs.size - 1))
            if (tabs.isNotEmpty()) {
                saved?.getBundle("active_state")?.let { tabs[idx].state = it }
                activate(tabs[idx])
            }
        } catch (_: Exception) {
        }
    }

    internal fun saveSessionNow() = saveSession()

    /** 비밀 탭은 저장하지 않음 */
    private fun saveSession() {
        if (!webReady) return
        val a = JSONArray()
        val keep = tabs.filter { !it.secret }
        for (t in keep) a.put(JSONObject().put("url", t.url).put("title", t.title).put("desktop", t.desktop).put("seen", t.seenAt).apply { if (t.pinned) put("pinned", true) })
        val o = JSONObject().put("tabs", a).put("active", maxOf(0, keep.indexOf(active)))
        writeFile("session.json", o.toString())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveSession()
        active?.takeIf { !it.secret }?.view?.let { v ->
            val b = Bundle()
            try {
                v.saveState(b)
                outState.putBundle("active_state", b)
            } catch (_: Exception) {
            }
        }
    }

    // ── 생명 주기·메모리 ────────────────────────────
    override fun onStart() {
        super.onStart()
        // 배포판은 끔 — 검사용(디버그) 빌드만 에뮬레이터 자동 검사가 페이지 상태를 읽을 수 있게 켬
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        shown = true
        tabs.forEach { it.view?.resumeTimers() } // keepAlive는 창이 다시 보일 때 FWebView가 스스로 풂
        MediaService.stop(this)
        active?.view?.let { priority(it, true) }
        checkShieldUpdate()
        if (leftAt > 0 && fireDue()) {
            fireNow(prefs.clearWhat, quiet = true)
            toast("오래 떠나 있어서 기록을 지움")
        }
        val away = leftAt > 0 && SystemClock.uptimeMillis() - leftAt > 30_000
        // 비밀 탭이 있으면 돌아올 때 잠금 (30초 안에 돌아오면 그대로)
        if (prefs.secretLock && tabs.any { it.secret } && away) {
            locked = true
            if (active?.secret == true) Secret.cover(this)
        }
        if (prefs.appLock && away) {
            appLocked = true
            Secret.lockApp(this)
        }
        if (webReady && tabs.none { it.live }) Wk.warmUp()
    }

    override fun onResume() {
        super.onResume()
        active?.view?.onResume()
        updateUi()
        if (webReady && !appLocked) Updater.checkOnStart(this)
        // 휴대폰 설정(기본 브라우저·자동 입력)에서 돌아오면 설정 화면의 상태를 새로
        if (tabs.any { it.port != null && Urls.internalPage(it.url) == "settings" }) sendToPages("settings", PageHost.settingsJson(this))
    }

    private val playingBehind get() = prefs.bgPlay && active?.mediaPlaying == true
    /** 앱 화면이 보이는 중 (onStart~onStop) */
    @Volatile private var shown = true

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        if (inPip || isInPictureInPictureMode) return
        if (playingBehind) {
            MediaService.start(this, active?.title ?: "")
            // 화면이 꺼져도 이 탭의 렌더러가 '보이지 않음'으로 밀려 멈추거나 정리되지 않게
            active?.view?.let { v -> try { v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) } catch (_: Exception) {} }
            // 창이 가려져도 웹 엔진이 영상을 멈추지 않게 (FWebView.keepAlive)
            (active?.view as? FWebView)?.keepAlive = true
            return
        }
        active?.view?.onPause()
    }

    override fun onStop() {
        super.onStop()
        shown = false
        prefs.flushStats()
        saveSession()
        leftAt = SystemClock.uptimeMillis()
        prefs.leftAt = System.currentTimeMillis()
        speaker.pauseIfHidden()
        // 화면을 떠나면 웹 페이지 타이머를 멈춰 배터리·CPU를 아낌 (뒤에서 재생·작은 화면 중이면 그대로)
        if (!playingBehind && !isInPictureInPictureMode) active?.view?.pauseTimers()
    }

    /** 홈으로 나갈 때 전체 화면 영상이면 작은 화면(PiP)으로 */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (prefs.pip && customView != null && Build.VERSION.SDK_INT >= 26) {
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            } catch (_: Exception) {
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        Video.pipChanged(this, inPip)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 앱이 뒤로 가거나 메모리가 부족하면 지금 탭 말고는 모두 잠재움
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) tabs.filter { it !== active }.forEach { sleep(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        tabs.filter { it !== active }.forEach { sleep(it) }
    }

    override fun onDestroy() {
        ui.removeCallbacks(sleeper)
        netCb?.let { cb -> try { getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } catch (_: Exception) {} }
        netCb = null
        speaker.shutdown()
        MediaService.stop(this)
        tabs.forEach { t -> closePort(t); t.view?.destroy(); t.view = null }
        if (isFinishing && tabs.any { it.secret }) Wk.dropSecret()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (tabsPanel.visibility == View.VISIBLE) renderTabs()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = onBack(fromButton = false)

    internal fun onBack(fromButton: Boolean) {
        val t = active
        if (appLocked) { moveTaskToBack(true); return }
        if (t != null && Urls.internalPage(t.url) == "warn") { leaveWarn(t); return }
        when {
            !fromButton && customView != null -> ChromeClient.hideCustom(this)
            !fromButton && Menu.close(this) -> {}
            !fromButton && findBar.visibility == View.VISIBLE -> closeFind()
            !fromButton && tabsPanel.visibility == View.VISIBLE -> hideTabs()
            !fromButton && urlBar.hasFocus() -> { urlBar.clearFocus(); hideKeyboard() }
            t != null && smartBack(t) -> {}
            t?.view?.canGoBack() == true -> { markNav(t); t.view?.goBack() }
            t != null && t.fromApp -> closeTab(t, backToApp = true)
            t != null && t.parentId != 0 && tabs.any { it.id == t.parentId } -> closeTab(t)
            !fromButton -> moveTaskToBack(true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> {
                val cb = fileCallback ?: return
                fileCallback = null
                val uris = if (resultCode == RESULT_OK && data != null) {
                    val clip = data.clipData
                    if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
                } else null
                cb.onReceiveValue(uris)
            }
            REQ_BG -> if (resultCode == RESULT_OK) data?.data?.let { PageHost.setBackground(this, it) }
            REQ_ROLE -> sendToPages("settings", PageHost.settingsJson(this))
            REQ_EXPORT -> if (resultCode == RESULT_OK) data?.data?.let { BookmarkIo.export(this, it) }
            REQ_IMPORT -> if (resultCode == RESULT_OK) data?.data?.let { BookmarkIo.import(this, it) }
            REQ_INSTALL -> Updater.onSystemResult(this, resultCode)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) {
            val cb = permissionDone
            permissionDone = null
            cb?.invoke(grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED })
        }
    }

    internal fun requestDefaultBrowser() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), REQ_ROLE)
                return
            } catch (_: Exception) {
            }
        }
        try {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: Exception) {
            toast("설정 › 애플리케이션 › 기본 앱에서 바꿀 수 있음")
        }
    }

    internal fun isDefaultBrowser(): Boolean {
        val rm = getSystemService(RoleManager::class.java) ?: return false
        return rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && rm.isRoleHeld(RoleManager.ROLE_BROWSER)
    }

    internal fun clearData(what: Collection<String>) {
        if ("history" in what) io.execute { history.clear() }
        if ("cache" in what) {
            val v = active?.view
            if (v != null) v.clearCache(true)
            else if (webReady) WebView(this).let { it.clearCache(true); it.destroy() }
            else io.execute { File(cacheDir, "WebView").deleteRecursively(); File(dataDir, "app_webview/Default/HTTP Cache").deleteRecursively() }
        }
        if ("cookies" in what) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
        if ("tabs" in what) {
            closed.clear()
            File(filesDir, "session.json").delete()
        }
    }

    /** 떠난 지 '떠나 있으면 지우기' 시간이 지났는지 */
    private fun fireDue(): Boolean {
        val m = prefs.fireAfter
        val at = prefs.leftAt
        return m > 0 && at > 0 && System.currentTimeMillis() - at > m * 60_000L
    }

    /** 🔥 모두 지우기 — 확인 후 탭·방문 기록·쿠키·캐시를 지움 */
    internal fun fire() {
        AlertDialog.Builder(this).setTitle("🔥 모두 지우기")
            .setMessage("열린 탭 ${tabs.size}개와 방문 기록·쿠키·사이트 데이터·캐시를 모두 지움 (즐겨찾기·설정은 남음). 로그인도 풀림")
            .setPositiveButton("모두 지우기") { _, _ -> fireNow(setOf("history", "cache", "cookies", "tabs"), quiet = false) }
            .setNegativeButton("취소", null).show()
    }

    internal fun fireNow(what: Set<String>, quiet: Boolean) {
        prefs.leftAt = 0
        if ("tabs" in what) {
            tabs.toList().forEach { destroyView(it) }
            val hadSecret = tabs.any { it.secret }
            tabs.clear()
            active = null
            closed.clear()
            if (hadSecret) { locked = false; Wk.dropSecret() }
        }
        clearData(what)
        if (!webReady) return
        if (tabs.isEmpty()) openTab(Urls.NEWTAB)
        updateTabCount()
        if (!quiet) toast("🔥 모두 지움")
    }

    /** 종료 — 설정에 따라 기록을 지우고 앱을 닫음 */
    internal fun exitApp() {
        if (prefs.clearOnExit) {
            val what = prefs.clearWhat
            if ("tabs" in what) {
                tabs.toList().forEach { destroyView(it) }
                tabs.clear()
            }
            clearData(what)
        }
        Wk.dropSecret()
        saveSession()
        io.execute { ui.post { finishAndRemoveTask() } }
    }

    // ── 저장 ────────────────────────────────────────
    internal fun saveNtp() = writeFileAsync("ntp.json", ntp.toJson())
    internal fun saveBookmarks() {
        val j = bookmarks.toJson()
        io.execute { writeFile("bookmarks.json", j); ui.post { LinksWidget.refresh(this) } }
    }
    internal fun saveReading() = writeFileAsync("reading.json", reading.toJson())

    private fun loadHidden() {
        try {
            val o = JSONObject(readFile("hidden.json") ?: return)
            for (k in o.keys()) {
                val a = o.getJSONArray(k)
                hidden[k] = (0 until a.length()).map { a.getString(it) }.toMutableList()
            }
        } catch (_: Exception) {
        }
    }

    internal fun saveHidden() {
        val o = JSONObject()
        hidden.forEach { (k, v) -> if (v.isNotEmpty()) o.put(k, JSONArray(v)) }
        writeFileAsync("hidden.json", o.toString())
    }

    internal fun readFile(name: String): String? = try {
        File(filesDir, name).takeIf { it.isFile }?.readText()
    } catch (_: Exception) {
        null
    }

    private fun writeFile(name: String, text: String) {
        try {
            val tmp = File(filesDir, "$name.tmp")
            tmp.writeText(text)
            tmp.renameTo(File(filesDir, name))
        } catch (_: Exception) {
        }
    }

    private fun writeFileAsync(name: String, text: String) = io.execute { writeFile(name, text) }

    // ── 작은 도우미 ─────────────────────────────────
    internal fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    internal fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    internal fun selectable(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return tv.resourceId
    }

    internal fun selectableBorderless(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return tv.resourceId
    }

    internal fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        imm.hideSoftInputFromWindow(root.windowToken, 0)
    }

    internal fun showKeyboard(v: View) {
        v.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT) }
    }

    internal fun copy(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("주소", text))
        if (Build.VERSION.SDK_INT < 33) toast("복사함")
    }

    internal fun enterFullscreen(v: View) {
        val decor = window.decorView as FrameLayout
        val frame = Video.wrap(this, v)
        decor.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.setBackgroundColor(0xFF000000.toInt())
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
        if (Build.VERSION.SDK_INT >= 31 && prefs.pip) {
            try { setPictureInPictureParams(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setAutoEnterEnabled(true).build()) } catch (_: Exception) {}
        }
    }

    internal fun exitFullscreen(v: View) {
        val frame = (v.parent as? View) ?: v
        (window.decorView as FrameLayout).removeView(frame)
        (v.parent as? ViewGroup)?.removeView(v)
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
        else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = 0 }
        if (Build.VERSION.SDK_INT >= 31) {
            try { setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) } catch (_: Exception) {}
        }
    }

    /** 터치 이벤트가 오면 막대 위치를 손 뗄 때 맞춤 */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) bar.settle()
        return super.dispatchTouchEvent(ev)
    }

    companion object {
        const val MAX_LIVE = 3
        const val REQ_FILE = 11
        const val REQ_BG = 12
        const val REQ_ROLE = 13
        const val REQ_PERM = 14
        const val REQ_EXPORT = 15
        const val REQ_IMPORT = 16
        const val REQ_NOTIFY = 17
        const val REQ_INSTALL = 18
        const val EXTRA_SECRET = "com.featherx.browser.SECRET"
        const val EXTRA_FOCUS = "com.featherx.browser.FOCUS"
        const val EXTRA_SHORTCUT = "com.featherx.browser.SHORTCUT"
    }
}
