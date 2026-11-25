package com.featherx.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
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
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * 깃털 브라우저 (안드로이드)
 * 대전제 1 빠르게: 앱 껍데기는 안드로이드 기본 부품만(추가 라이브러리 없음), 광고·추적 차단, 내부 화면은 앱 안 파일
 * 대전제 2 가볍게: 깨어 있는 탭은 최대 3개, 안 보는 탭은 잠재움(웹뷰 해제), 방패 표는 메모리 매핑
 */
class MainActivity : Activity() {
    internal lateinit var prefs: Prefs
    internal lateinit var pages: InternalPages
    internal val history by lazy { HistoryDb(applicationContext) }
    @Volatile internal var shield: Shield? = null
    internal val io = Executors.newSingleThreadExecutor()
    /** 인터넷에서 받는 일(아이콘)은 따로 — 기록 찾기가 기다리지 않게 */
    internal val net = Executors.newSingleThreadExecutor()
    internal val ui = Handler(Looper.getMainLooper())
    internal lateinit var ntp: Ntp
    internal lateinit var bookmarks: Bookmarks
    internal var ntpUndo: Pair<Ntp.Tile, Int>? = null

    internal val tabs = ArrayList<Tab>()
    internal var active: Tab? = null
    private var nextId = 1

    private lateinit var root: LinearLayout
    private lateinit var holder: FrameLayout
    private lateinit var urlBar: EditText
    private lateinit var siteBtn: ImageButton
    private lateinit var reloadBtn: ImageButton
    private lateinit var progress: ProgressBar
    private lateinit var backBtn: ImageButton
    private lateinit var fwdBtn: ImageButton
    private lateinit var tabCount: TextView
    private lateinit var bottomBar: View
    private lateinit var suggestBox: ScrollView
    private lateinit var suggestList: LinearLayout
    private lateinit var tabsPanel: View
    private lateinit var tabsList: LinearLayout
    private lateinit var findBar: View
    private lateinit var findText: EditText
    private lateinit var findCount: TextView

    internal var fontRegular: Typeface? = null
    internal var fontSemi: Typeface? = null
    internal var customView: View? = null
    internal var customCallback: android.webkit.WebChromeClient.CustomViewCallback? = null
    internal var fileCallback: ValueCallback<Array<Uri>>? = null
    internal var permissionDone: ((Boolean) -> Unit)? = null
    internal var defaultUa = ""
    private var suggestRun: Runnable? = null

    // ── 시작 ─────────────────────────────────────────
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pages = InternalPages(assets, filesDir)
        ntp = Ntp.parse(readFile("ntp.json"))
        bookmarks = Bookmarks.parse(readFile("bookmarks.json"))
        setContentView(R.layout.activity_main)
        bindViews()
        loadFonts()
        setupInsets()
        defaultUa = WebSettings.getDefaultUserAgent(this)
        io.execute { loadShield(); history.prune() }

        restoreSession(savedInstanceState)
        handleIntent(intent, cold = true)
        if (tabs.isEmpty()) openTab(Urls.NEWTAB)
        ui.postDelayed(sleeper, 60_000)
    }

    private fun bindViews() {
        root = findViewById(R.id.root)
        holder = findViewById(R.id.web_holder)
        urlBar = findViewById(R.id.url)
        siteBtn = findViewById(R.id.btn_site)
        reloadBtn = findViewById(R.id.btn_reload)
        progress = findViewById(R.id.progress)
        backBtn = findViewById(R.id.btn_back)
        fwdBtn = findViewById(R.id.btn_forward)
        tabCount = findViewById(R.id.tab_count)
        bottomBar = findViewById(R.id.bottombar)
        suggestBox = findViewById(R.id.suggest)
        suggestList = findViewById(R.id.suggest_list)
        tabsPanel = findViewById(R.id.tabs_panel)
        tabsList = findViewById(R.id.tabs_list)
        findBar = findViewById(R.id.find_bar)
        findText = findViewById(R.id.find_text)
        findCount = findViewById(R.id.find_count)

        backBtn.setOnClickListener { active?.view?.let { if (it.canGoBack()) it.goBack() } }
        fwdBtn.setOnClickListener { active?.view?.let { if (it.canGoForward()) it.goForward() } }
        findViewById<View>(R.id.btn_home).setOnClickListener { active?.let { go(it, Urls.NEWTAB) } }
        findViewById<View>(R.id.btn_tabs).setOnClickListener { showTabs() }
        findViewById<View>(R.id.btn_menu).setOnClickListener { showMenu(it) }
        reloadBtn.setOnClickListener {
            val v = active?.view ?: return@setOnClickListener
            if (active?.loading == true) v.stopLoading() else v.reload()
        }
        siteBtn.setOnClickListener { showSiteInfo() }

        urlBar.setOnFocusChangeListener { _, focused ->
            val t = active
            if (focused) {
                urlBar.setText(t?.let { Urls.editable(it.url) } ?: "")
                urlBar.selectAll()
                showSuggest("")
            } else {
                suggestBox.visibility = View.GONE
                updateUrlBar()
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

    private fun loadFonts() {
        try {
            fontRegular = Typeface.createFromAsset(assets, "fonts/pretendard-regular.ttf")
            fontSemi = Typeface.createFromAsset(assets, "fonts/pretendard-semibold.ttf")
        } catch (_: Exception) {
        }
        urlBar.typeface = fontRegular
        findText.typeface = fontRegular
        tabCount.typeface = fontSemi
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
            val imeOn = ins.isVisible(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            // 키보드가 떠 있으면 아래 막대를 숨겨 화면을 넓게
            bottomBar.visibility = if (imeOn) View.GONE else View.VISIBLE
            WindowInsets.CONSUMED
        }
    }

    /** 방패 표를 APK에서 메모리 매핑 (압축하지 않고 넣어 둠) */
    private fun loadShield() {
        fun map(name: String): ByteBuffer? = try {
            assets.openFd(name).use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
        } catch (_: Exception) {
            null
        }
        shield = Shield(map("shield/net.fbs"), map("shield/cosm.fbs"))
    }

    // ── 탭 ──────────────────────────────────────────
    internal fun newTab(url: String): Tab {
        val t = Tab(nextId++)
        t.url = url
        t.title = if (Urls.isInternal(url)) "새 탭" else (Urls.hostOf(url)?.removePrefix("www.") ?: url)
        return t
    }

    /** 새 탭 열기 — 뒤에서 여는 탭은 웹뷰를 만들지 않고 잠든 채로 둠 (눌러야 불러옴) */
    internal fun openTab(url: String, background: Boolean = false, parent: Tab? = null, fromApp: Boolean = false): Tab {
        val t = newTab(url)
        t.fromApp = fromApp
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

    internal fun activate(t: Tab) {
        val prev = active
        if (prev === t && t.view?.parent != null) return
        prev?.let { p ->
            p.lastUsed = SystemClock.uptimeMillis()
            p.view?.let { v -> v.onPause(); holder.removeView(v) }
        }
        active = t
        t.lastUsed = SystemClock.uptimeMillis()
        if (t.view == null) wake(t)
        t.view?.let { v ->
            (v.parent as? ViewGroup)?.removeView(v)
            holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            v.onResume()
        }
        closeFind()
        updateUi()
        trimLive()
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
        val b = Bundle()
        try {
            v.saveState(b)
            t.state = b
        } catch (_: Exception) {
            t.state = null
        }
        closePort(t)
        v.stopLoading()
        (v.parent as? ViewGroup)?.removeView(v)
        v.destroy()
        t.view = null
        t.loading = false
    }

    /** 깨어 있는 탭은 지금 탭 포함 최대 3개 */
    private fun trimLive(max: Int = MAX_LIVE) {
        val live = tabs.filter { it.live && it !== active }.sortedByDescending { it.lastUsed }
        live.drop(maxOf(0, max - 1)).forEach { sleep(it) }
    }

    /** 1분마다: 설정한 시간 동안 안 본 탭 잠재우기 */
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

    internal fun closeTab(t: Tab, backToApp: Boolean = false) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        tabs.removeAt(i)
        closePort(t)
        t.view?.let { v -> (v.parent as? ViewGroup)?.removeView(v); v.destroy() }
        t.view = null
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

    private fun closeAll() {
        tabs.toList().forEach { t -> closePort(t); t.view?.let { v -> (v.parent as? ViewGroup)?.removeView(v); v.destroy() } }
        tabs.clear()
        active = null
        hideTabs()
        openTab(Urls.NEWTAB)
    }

    internal fun tabOf(v: WebView?): Tab? = tabs.firstOrNull { it.view === v }

    // ── 웹뷰 ────────────────────────────────────────
    @SuppressLint("SetJavaScriptEnabled")
    internal fun makeView(t: Tab): WebView {
        val v = WebView(this)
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
        s.textZoom = prefs.textZoom
        s.userAgentString = if (t.desktop) desktopUa() else null
        applyDark(v)
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, true)
        v.webViewClient = WebClient(this, t)
        v.webChromeClient = ChromeClient(this, t)
        v.setDownloadListener { url, ua, cd, mime, _ -> Downloads.start(this, url, ua, cd, mime) }
        v.setFindListener { cur, total, done -> if (done || total > 0) findCount.text = if (total == 0) "0/0" else "${cur + 1}/$total" }
        v.setOnLongClickListener { LinkMenu.show(this, v) }
        return v
    }

    /** PC 버전 보기 — 데스크톱 크롬과 같은 형식이되 웹뷰 표시(wv)는 그대로 둠 (구글 탐지를 속이지 않음) */
    private fun desktopUa(): String {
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

    /** 주소 열기 — 구글 메일·캘린더는 앱으로, 나머지는 이 탭에서 */
    internal fun go(t: Tab, url: String, typed: Boolean = false) {
        if (routeGoogle(t, url)) return
        if (!Urls.isHttp(url) && !Urls.isInternal(url)) {
            External.openScheme(this, url, true) { fb -> go(t, fb) }
            return
        }
        t.typedNext = typed
        if (t.view == null) {
            t.url = url
            if (t === active) wake(t) else return
        } else load(t, url)
    }

    private fun load(t: Tab, url: String) {
        t.url = url
        if (Urls.isInternal(url)) {
            t.internal = true
            t.pageHost = null
        }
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
    }

    internal fun updateUrlBar() {
        val t = active ?: return
        if (!urlBar.hasFocus()) urlBar.setText(Urls.display(t.url))
        val icon = when {
            Urls.isInternal(t.url) || t.url.isEmpty() -> R.drawable.ic_search
            t.url.startsWith("https://") -> R.drawable.ic_lock
            else -> R.drawable.ic_info
        }
        siteBtn.setImageResource(icon)
        reloadBtn.setImageResource(if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh)
        reloadBtn.contentDescription = if (t.loading) "멈춤" else "새로 고침"
    }

    internal fun updateNav() {
        val v = active?.view
        backBtn.alpha = if (v?.canGoBack() == true || active?.fromApp == true || (active?.parentId ?: 0) != 0) 1f else 0.35f
        fwdBtn.alpha = if (v?.canGoForward() == true) 1f else 0.35f
    }

    internal fun updateProgress(t: Tab) {
        if (t !== active) return
        progress.visibility = if (t.loading && t.progress < 100) View.VISIBLE else View.GONE
        progress.progress = t.progress
        reloadBtn.setImageResource(if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh)
    }

    private fun updateTabCount() {
        tabCount.text = if (tabs.size > 99) ":D" else tabs.size.toString()
    }

    // ── 주소창 ──────────────────────────────────────
    private fun submitUrl(text: String) {
        val t = active ?: return
        val url = Omnibox.resolve(text, prefs.engine) ?: return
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
        io.execute {
            val hist = try { history.suggest(text, 8) } catch (_: Exception) { emptyList() }
            ui.post {
                if (!urlBar.hasFocus() || urlBar.text.toString().trim() != text) return@post
                suggestList.removeAllViews()
                val target = Omnibox.resolve(text, engine) ?: return@post
                val kw = Omnibox.keyword(text)
                val first = when {
                    kw != null -> "${kw.first}에서 '${kw.second}' 검색"
                    target.startsWith(engine.searchUrl("").substringBefore("?")) -> "${engine.label}에서 '$text' 검색"
                    else -> target
                }
                addSuggest("🔍", first, "", target)
                val seen = HashSet<String>()
                for (b in bm) if (seen.add(b.url)) addSuggest("⭐", b.title, b.url, b.url)
                for (h in hist) if (seen.add(h.url) && seen.size <= 9) addSuggest("🕘", h.title.ifEmpty { h.url }, h.url, h.url)
            }
        }
    }

    private fun addSuggest(emoji: String, title: String, sub: String, url: String) {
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
            val t = active ?: return@setOnClickListener
            urlBar.clearFocus()
            hideKeyboard()
            go(t, url, typed = true)
        }
        suggestList.addView(row)
    }

    // ── 탭 목록 ─────────────────────────────────────
    private fun showTabs() {
        urlBar.clearFocus()
        hideKeyboard()
        renderTabs()
        tabsPanel.visibility = View.VISIBLE
    }

    private fun hideTabs() {
        tabsPanel.visibility = View.GONE
    }

    private fun renderTabs() {
        findViewById<TextView>(R.id.tabs_title).text = "탭 ${tabs.size}개"
        tabsList.removeAllViews()
        for (t in tabs) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.HORIZONTAL
            card.gravity = Gravity.CENTER_VERTICAL
            card.background = getDrawable(if (t === active) R.drawable.card_on_bg else R.drawable.card_bg)
            card.setPadding(dp(16), dp(12), dp(4), dp(12))
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            val title = TextView(this)
            title.text = t.title.ifEmpty { "새 탭" }
            title.typeface = fontSemi
            title.textSize = 15f
            title.setTextColor(getColor(R.color.text))
            title.isSingleLine = true
            title.ellipsize = android.text.TextUtils.TruncateAt.END
            val sub = TextView(this)
            sub.text = (Urls.display(t.url).ifEmpty { "첫 화면" }) + if (!t.live && t !== active) " · 잠듦" else ""
            sub.typeface = fontRegular
            sub.textSize = 12.5f
            sub.setTextColor(getColor(R.color.text3))
            sub.isSingleLine = true
            sub.ellipsize = android.text.TextUtils.TruncateAt.END
            col.addView(title)
            col.addView(sub)
            card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val x = ImageButton(this)
            x.setImageResource(R.drawable.ic_close)
            x.background = getDrawable(selectableBorderless())
            x.contentDescription = "탭 닫기"
            x.setOnClickListener { closeTab(t) }
            card.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
            card.setOnClickListener { hideTabs(); activate(t) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            tabsList.addView(card, lp)
        }
    }

    // ── 메뉴 ────────────────────────────────────────
    private fun showMenu(anchor: View) {
        val t = active ?: return
        val web = Urls.isHttp(t.url)
        val pm = PopupMenu(this, anchor, Gravity.END)
        val m = pm.menu
        m.add(0, 1, 0, "새 탭")
        if (web) m.add(0, 2, 1, if (bookmarks.find(t.url) != null) "★ 즐겨찾기에서 빼기" else "☆ 즐겨찾기에 추가")
        m.add(0, 3, 2, "즐겨찾기")
        m.add(0, 4, 3, "방문 기록")
        if (web) {
            m.add(0, 5, 4, "페이지에서 찾기")
            m.add(0, 6, 5, "공유")
            m.add(0, 7, 6, "PC 버전 보기").setCheckable(true).isChecked = t.desktop
            m.add(0, 8, 7, "방패: 광고·추적 ${t.blocked.get()}개 막음")
            m.add(0, 10, 8, "다른 브라우저로 열기")
        }
        m.add(0, 9, 9, "설정")
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> openTab(Urls.NEWTAB)
                2 -> toggleBookmark(t)
                3 -> go(t, "${Urls.INTERNAL}/bookmarks")
                4 -> go(t, "${Urls.INTERNAL}/history")
                5 -> openFind()
                6 -> share(t)
                7 -> toggleDesktop(t)
                8 -> showSiteInfo()
                9 -> go(t, "${Urls.INTERNAL}/settings")
                10 -> External.openCustomTab(this, t.url, getColor(R.color.bar))
            }
            true
        }
        pm.show()
    }

    private fun toggleBookmark(t: Tab) {
        val b = bookmarks.find(t.url)
        if (b != null) {
            bookmarks.remove(b.id)
            toast("즐겨찾기에서 뺌")
        } else {
            bookmarks.add(t.title, t.url)
            toast("즐겨찾기에 추가함")
        }
        saveBookmarks()
    }

    private fun share(t: Tab) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.url).putExtra(Intent.EXTRA_SUBJECT, t.title)
        startActivity(Intent.createChooser(i, "공유"))
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        val v = t.view ?: return
        v.settings.userAgentString = if (t.desktop) desktopUa() else null
        v.settings.loadWithOverviewMode = true
        v.reload()
    }

    /** 사이트 정보 — 보안 연결, 이 사이트 방패 끄기·켜기 */
    private fun showSiteInfo() {
        val t = active ?: return
        val host = Urls.hostOf(t.url)
        if (host == null || Urls.isInternal(t.url)) {
            urlBar.requestFocus()
            showKeyboard(urlBar)
            return
        }
        val secure = t.url.startsWith("https://")
        val off = prefs.shieldOff.contains(host)
        val msg = buildString {
            append(if (secure) "🔒 보안 연결(HTTPS)" else "⚠️ 보안 연결이 아님 — 비밀번호·카드 번호를 넣지 마세요")
            append("\n\n🛡️ 광고·추적 ")
            append(if (!prefs.shield) "차단 꺼짐 (설정)" else if (off) "차단을 끈 사이트" else "${t.blocked.get()}개 막음")
        }
        val b = AlertDialog.Builder(this).setTitle(host).setMessage(msg).setNegativeButton("닫기", null)
        if (prefs.shield) b.setPositiveButton(if (off) "이 사이트에서 다시 막기" else "이 사이트에서 차단 끄기") { _, _ ->
            prefs.shieldOff = if (off) prefs.shieldOff - host else prefs.shieldOff + host
            t.view?.reload()
        }
        b.show()
    }

    // ── 찾기 ────────────────────────────────────────
    private fun openFind() {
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

    // ── 다른 앱에서 온 주소 ─────────────────────────
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, cold = false)
    }

    private fun handleIntent(i: Intent?, cold: Boolean) {
        if (i == null || (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val url: String? = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf { Urls.isHttp(it) }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(android.app.SearchManager.QUERY)?.let { Omnibox.resolve(it, prefs.engine) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { txt ->
                Regex("https?://\\S+").find(txt)?.value ?: Omnibox.resolve(txt, prefs.engine)
            }
            else -> null
        }
        if (url == null) return
        if (GoogleRoute.classify(url) == GoogleNav.SERVICE && routeGoogle(null, url)) return
        hideTabs()
        // 다른 앱이 연 주소: 뒤로 가기로 다 돌아가면 그 앱으로 (처음 켤 때 첫 화면이 비어 있으면 그 탭을 씀)
        openTab(url, fromApp = i.action == Intent.ACTION_VIEW)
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

    private fun saveSession() {
        val a = JSONArray()
        for (t in tabs) a.put(JSONObject().put("url", t.url).put("title", t.title).put("desktop", t.desktop))
        val o = JSONObject().put("tabs", a).put("active", maxOf(0, tabs.indexOf(active)))
        writeFile("session.json", o.toString())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveSession()
        active?.view?.let { v ->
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
        WebView.setWebContentsDebuggingEnabled(false)
        tabs.forEach { it.view?.resumeTimers() }
    }

    override fun onResume() {
        super.onResume()
        active?.view?.onResume()
        updateUi()
    }

    override fun onPause() {
        super.onPause()
        active?.view?.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onStop() {
        super.onStop()
        saveSession()
        // 화면을 떠나면 웹 페이지 타이머를 멈춰 배터리·CPU를 아낌
        active?.view?.pauseTimers()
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
        tabs.forEach { t -> closePort(t); t.view?.destroy(); t.view = null }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (tabsPanel.visibility == View.VISIBLE) renderTabs()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val t = active
        when {
            customView != null -> ChromeClient.hideCustom(this)
            findBar.visibility == View.VISIBLE -> closeFind()
            tabsPanel.visibility == View.VISIBLE -> hideTabs()
            urlBar.hasFocus() -> { urlBar.clearFocus(); hideKeyboard() }
            t?.view?.canGoBack() == true -> t.view?.goBack()
            t != null && t.fromApp -> closeTab(t, backToApp = true)
            t != null && t.parentId != 0 && tabs.any { it.id == t.parentId } -> closeTab(t)
            else -> moveTaskToBack(true)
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

    internal fun clearData(what: List<String>) {
        if ("history" in what) io.execute { history.clear() }
        if ("cache" in what) {
            val v = active?.view
            if (v != null) v.clearCache(true) else WebView(this).let { it.clearCache(true); it.destroy() }
        }
        if ("cookies" in what) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    // ── 저장 ────────────────────────────────────────
    internal fun saveNtp() = writeFileAsync("ntp.json", ntp.toJson())
    internal fun saveBookmarks() = writeFileAsync("bookmarks.json", bookmarks.toJson())

    private fun readFile(name: String): String? = try {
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

    private fun selectable(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return tv.resourceId
    }

    private fun selectableBorderless(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return tv.resourceId
    }

    internal fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        imm.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun showKeyboard(v: View) {
        v.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT) }
    }

    internal fun copy(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("주소", text))
        if (Build.VERSION.SDK_INT < 33) toast("복사함")
    }

    internal fun enterFullscreen(v: View) {
        val decor = window.decorView as FrameLayout
        decor.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        v.setBackgroundColor(0xFF000000.toInt())
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    internal fun exitFullscreen(v: View) {
        (window.decorView as FrameLayout).removeView(v)
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
        else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = 0 }
    }

    companion object {
        const val MAX_LIVE = 3
        const val REQ_FILE = 11
        const val REQ_BG = 12
        const val REQ_ROLE = 13
        const val REQ_PERM = 14
    }
}
