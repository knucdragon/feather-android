package com.featherx.tube

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale

/**
 * 깃털뮤직 — 유튜브 음악을 소리만 (영상은 받지 않아 가볍고 데이터를 아낌)
 * 홈(다시 듣기·좋아요·내 플레이리스트·인기 음악) / 검색(유튜브 뮤직 노래) / 라디오(실시간 방송) / 보관함
 * 작은 플레이어 → 지금 재생 중(앨범아트·좋아요·담기·셔플·반복·다음 곡)
 */
class MusicActivity : Activity() {
    private enum class Tab { HOME, SEARCH, RADIO, LIB }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var col: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var topNormal: LinearLayout
    private lateinit var topSearch: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var homeBox: LinearLayout
    private lateinit var homeScroll: ScrollView
    private lateinit var searchList: LinearLayout
    private lateinit var searchScroll: ScrollView
    private lateinit var libBox: LinearLayout
    private lateinit var libScroll: ScrollView
    private lateinit var radioBox: LinearLayout
    private lateinit var radioScroll: ScrollView
    /** 보관함·홈에서 연 목록 (좋아요·최근·플레이리스트) */
    private var detail: ScrollView? = null
    private var detailKey: String? = null
    private lateinit var navBox: LinearLayout
    private val navIcons = HashMap<Tab, ImageView>()
    private val navLabels = HashMap<Tab, TextView>()
    private val navItems = HashMap<Tab, View>()

    // 작은 플레이어
    private lateinit var mini: LinearLayout
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: ImageView
    private lateinit var miniBar: View
    private lateinit var miniBarWrap: FrameLayout

    // 지금 재생 중
    private lateinit var np: FrameLayout
    private lateinit var npArt: ImageView
    private lateinit var npTitle: TextView
    private lateinit var npSub: TextView
    /** 라디오: 지금 나오는 곡 (MBC·SBS) — 누르면 '라디오에서 나온 곡' */
    private lateinit var npSong: TextView
    /** 라디오 '곡 찾기' (곡 정보를 안 주는 KBS·CBS·교통방송 등) */
    private lateinit var npFind: TextView
    private lateinit var npLike: ImageView
    private lateinit var npSeek: SeekBar
    private lateinit var npPos: TextView
    private lateinit var npDur: TextView
    private lateinit var npPlay: ImageView
    private lateinit var npShuffle: ImageView
    private lateinit var npRepeat: ImageView
    private var npArtFor: String? = null
    private var seeking = false
    private lateinit var npArtWrap: View
    private lateinit var npAb: TextView
    /** 앨범아트 아래 지금 부르는 가사 두 줄 (멜론·스포티파이처럼 플레이어에서 바로) */
    private lateinit var npLyric: TextView
    /** 소리가 나가는 곳 (이어폰·차·폰) */
    private lateinit var npRoute: TextView
    // 노래일 때만 / 라디오일 때만 보이는 것
    private lateinit var npAdd: View
    private lateinit var npMix: View
    private lateinit var npSongBtns: View
    private lateinit var npRadioBtns: View
    private lateinit var npSleepT: TextView
    /** 지금 재생 화면이 라디오 모양인지 */
    private var npLive: Boolean? = null

    // 가사 (앨범아트 자리에)
    private lateinit var lyrPanel: LinearLayout
    private lateinit var lyrScroll: ScrollView
    private lateinit var lyrBox: LinearLayout
    private lateinit var lyrInfo: TextView
    private lateinit var lyrAb: TextView
    private lateinit var lyrLabel: TextView
    private var lyrFor: String? = null
    private var lyr: Lyrics.Result? = null
    private var lyrCur = -1
    private var lyrTouchAt = 0L
    private var abPendingA = -1L
    private var abPendingFor: String? = null

    private var tab = Tab.HOME
    private var insetTop = 0
    private var insetBottom = 0
    private var started = false
    private var controller: ListenableFuture<MediaController>? = null
    private var lastSnack: View? = null
    private var homeKey = ""
    private var searchedFor = ""
    private val badArt = HashSet<String>()

    private val land get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Lyrics.init(this)
        Charts.init(this)
        KidsRec.init(this)
        chartKind = Charts.allKey()
        // 키즈 모드: 이어 듣기도 동요만
        Mq.radioFrom = { ex -> if (Prefs.mKids) KidsRec.pool(ex) else null }
        Ai.init(this)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        build()
        setContentView(root)
        lightBars(!Ui.dark)
        val t = savedInstanceState?.getString("tab")?.let { n -> Tab.values().firstOrNull { it.name == n } } ?: Tab.HOME
        selectTab(t)
        Mq.listeners.add(onQueue)
        RadioNow.listeners.add(onShows)
        RadioSong.listeners.add(onShows)
        RadioSong.histListeners.add(onHeard)
        RadioSong.warm()
        Prefs.listeners.add(onPrefs)
        AudioOut.listeners.add(onRoute)
        kidsShown = Prefs.mKids
        AutoMusic.kidsListeners.add(onKids)
        handleIntent(intent)
        if (savedInstanceState?.getBoolean("np") == true && Mq.current() != null) showNp(false)
        // 플레이어·재생 서비스는 첫 화면을 그린 뒤 한가할 때 (앱이 빨리 뜨게)
        Looper.myQueue().addIdleHandler {
            if (!isFinishing && !isDestroyed) {
                Hub.player(this).let {
                    it.removeListener(playerUi)
                    it.addListener(playerUi)
                }
                ensureSession()
                updatePlayer()
            }
            false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", tab.name)
        outState.putBoolean("np", np.visibility == View.VISIBLE)
    }

    private fun ensureSession() {
        if (controller != null) return
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStart() {
        super.onStart()
        started = true
        Hub.peek()?.let {
            it.removeListener(playerUi)
            it.addListener(playerUi)
        }
        AudioOut.notice = { msg, e -> runOnUiThread { if (started) snack(msg, e) } }
        Mq.notice = { msg -> if (started) snack(msg, "⚠️") }
        AppUpdate.attach(this) { m, e, act, f -> if (started) snack(m, e, act, f) }
        if (tab == Tab.HOME) renderHome(false)
        updatePlayer()
        tick()
    }

    override fun onStop() {
        started = false
        // 화면을 벗어나면 마이크를 바로 끔
        findSheet?.dismiss()
        AppUpdate.detach()
        AudioOut.notice = null
        Mq.notice = null
        main.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        Mq.listeners.remove(onQueue)
        RadioNow.listeners.remove(onShows)
        RadioSong.listeners.remove(onShows)
        RadioSong.histListeners.remove(onHeard)
        Prefs.listeners.remove(onPrefs)
        AudioOut.listeners.remove(onRoute)
        AutoMusic.kidsListeners.remove(onKids)
        Hub.peek()?.removeListener(playerUi)
        controller?.let { MediaController.releaseFuture(it) }
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** 알림에서 열기 · 유튜브 뮤직 링크 · '공유 → 깃털뮤직' */
    private fun handleIntent(i: Intent?) {
        i ?: return
        if (i.getBooleanExtra("expand", false)) {
            i.removeExtra("expand")
            if (Mq.current() != null) showNp(false)
            return
        }
        // ChatGPT 로그인을 마치고 돌아옴
        if (i.data?.scheme == "feathermusic") {
            i.data = null
            renderHome(true)
            return
        }
        val text = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        i.action = null
        val id = Yt.idOf(Regex("https?://\\S+").find(text)?.value ?: text) ?: run {
            snack("노래 링크가 아니에요", "🤔")
            return
        }
        snack("노래를 여는 중…", "🎵")
        Yt.io.execute {
            val v = try { Yt.vid(Yt.info(id)) } catch (_: Throwable) { Vid(id, "") }
            main.post {
                Mq.start(listOf(v), 0)
                showNp(true)
            }
        }
    }

    // ── 화면 짜기 ──
    private fun build() {
        root = FrameLayout(this).apply { setBackgroundColor(Ui.bg) }
        col = Ui.lin(this)
        root.addView(col, Ui.flp(-1, -1))

        val top = FrameLayout(this)
        topNormal = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(14), 0, dp(4), 0) }
        topNormal.addView(ImageView(this).apply { setImageResource(R.drawable.logo_char) }, Ui.lp(dp(32), dp(32)))
        topNormal.addView(Ui.tv(this, Brand.name, 20f, Ui.fg, Ui.title(this)).apply { letterSpacing = -0.03f }, Ui.lp(-2, -2).apply { marginStart = dp(6) })
        topNormal.setOnClickListener { selectTab(Tab.HOME) }
        topNormal.addView(View(this), Ui.lp(0, 1, 1f))
        // 키즈 모드 단추 (켜면 동요만 — 끌 때는 길게 눌러야 해서 아이가 잘못 눌러도 안 꺼짐)
        kidsHolder = FrameLayout(this)
        topNormal.addView(kidsHolder, Ui.lp(-2, -2).apply { marginEnd = dp(2) })
        updateKidsBtn()
        topNormal.addView(Ui.icon(this, R.drawable.ic_search, Ui.fg, desc = "검색") { selectTab(Tab.SEARCH) })
        topNormal.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg, desc = "설정") { openSettings() })
        top.addView(topNormal, Ui.flp(-1, -1))

        topSearch = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(4), 0, dp(12), 0); visibility = View.GONE }
        topSearch.addView(Ui.icon(this, R.drawable.ic_back, Ui.fg, desc = "닫기") { closeSearch() })
        searchBox = EditText(this).apply {
            hint = if (Prefs.mKids) "동요 검색" else "노래·가수 검색"
            setHintTextColor(Ui.fg3)
            setTextColor(Ui.fg)
            textSize = 16f
            typeface = Ui.reg(this@MusicActivity)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = Ui.rect(Ui.soft, dp(20).toFloat())
            setPadding(dp(16), 0, dp(16), 0)
            setOnEditorActionListener { _, _, ev ->
                if (ev == null || ev.action == KeyEvent.ACTION_DOWN) search(text.toString())
                true
            }
        }
        topSearch.addView(searchBox, Ui.lp(0, dp(40), 1f))
        top.addView(topSearch, Ui.flp(-1, -1))
        col.addView(top, Ui.lp(-1, dp(56)))

        content = FrameLayout(this)
        col.addView(content, Ui.lp(-1, 0, 1f))
        homeBox = Ui.lin(this).apply { setPadding(0, 0, 0, dp(24)) }
        homeScroll = scroller(homeBox)
        searchList = Ui.lin(this).apply { setPadding(0, dp(4), 0, dp(24)) }
        searchScroll = scroller(searchList)
        libBox = Ui.lin(this).apply { setPadding(0, 0, 0, dp(24)) }
        libScroll = scroller(libBox)
        radioBox = Ui.lin(this).apply { setPadding(0, 0, 0, dp(24)) }
        radioScroll = scroller(radioBox)
        listOf(homeScroll, searchScroll, radioScroll, libScroll).forEach { content.addView(it, Ui.flp(-1, -1)) }

        buildMini()
        buildNav()
        buildNp()

        root.setOnApplyWindowInsetsListener { _, ins ->
            applyInsets(ins)
            ins
        }
    }

    private fun scroller(inner: View): ScrollView = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(inner, ViewGroup.LayoutParams(-1, -2))
        visibility = View.GONE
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
        np.setPadding(left, top, right, bottom)
    }

    private fun buildMini() {
        mini = Ui.lin(this)
        mini.visibility = View.GONE
        miniBarWrap = FrameLayout(this).apply { setBackgroundColor(Ui.line) }
        miniBar = View(this).apply { setBackgroundColor(ACC) }
        miniBarWrap.addView(miniBar, Ui.flp(0, -1))
        mini.addView(miniBarWrap, Ui.lp(-1, dp(2)))
        val row = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(12), dp(8), dp(4), dp(8)) }
        miniArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Ui.clip(miniArt, dp(6).toFloat())
        row.addView(miniArt, Ui.lp(dp(44), dp(44)))
        val tx = Ui.lin(this).apply { setPadding(dp(12), 0, dp(8), 0) }
        miniTitle = Ui.tv(this, "", 14.5f, Ui.fg, Ui.semi(this), 1)
        miniSub = Ui.tv(this, "", 12.5f, Ui.fg2, null, 1)
        tx.addView(miniTitle)
        tx.addView(miniSub, Ui.lp(-1, -2).apply { topMargin = dp(3) })
        row.addView(tx, Ui.lp(0, -2, 1f))
        miniPlay = Ui.icon(this, R.drawable.ic_play, Ui.fg, 44, 9, "재생") { Mq.toggle() }
        row.addView(miniPlay)
        row.addView(Ui.icon(this, R.drawable.ic_next, Ui.fg, 44, 10, "다음 곡으로 넘기기") { Mq.next() })
        mini.addView(row)
        Ui.press(row, null, 0f)
        row.setOnClickListener { showNp(true) }
        miniGestures(row)
        mini.setBackgroundColor(if (Ui.dark) 0xFF1E1E1E.toInt() else 0xFFF9FAFB.toInt())
        col.addView(mini, Ui.lp(-1, -2))
    }

    private fun buildNav() {
        navBox = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
        navBox.setBackgroundColor(Ui.bg)
        val line = View(this).apply { setBackgroundColor(Ui.line) }
        col.addView(line, Ui.lp(-1, 1))
        fun item(t: Tab, icon: Int, label: String) {
            val b = Ui.lin(this, true, Gravity.CENTER).apply { setPadding(0, dp(6), 0, dp(6)) }
            val iv = ImageView(this).apply { setImageResource(icon) }
            b.addView(iv, Ui.lp(dp(24), dp(24)))
            val tv = Ui.tv(this, label, 11f, Ui.fg2, Ui.semi(this))
            b.addView(tv, Ui.lp(-2, -2).apply { topMargin = dp(3) })
            Ui.press(b, null, dp(28).toFloat())
            b.setOnClickListener { if (tab == t) toTop(t) else selectTab(t) }
            navIcons[t] = iv
            navLabels[t] = tv
            navItems[t] = b
            navBox.addView(b, Ui.lp(0, dp(56), 1f))
        }
        item(Tab.HOME, R.drawable.ic_home, "홈")
        item(Tab.SEARCH, R.drawable.ic_search, "검색")
        item(Tab.RADIO, R.drawable.ic_radio, "라디오")
        item(Tab.LIB, R.drawable.ic_library, "보관함")
        // 키즈 모드엔 라디오 탭을 숨김 (동요만)
        navItems[Tab.RADIO]?.visibility = if (Prefs.mKids) View.GONE else View.VISIBLE
        col.addView(navBox, Ui.lp(-1, dp(56)))
    }

    private fun selectTab(want: Tab) {
        // 키즈 모드엔 라디오 탭이 없음
        val t = if (want == Tab.RADIO && Prefs.mKids) Tab.HOME else want
        closeDetail()
        tab = t
        homeScroll.visibility = if (t == Tab.HOME) View.VISIBLE else View.GONE
        searchScroll.visibility = if (t == Tab.SEARCH) View.VISIBLE else View.GONE
        radioScroll.visibility = if (t == Tab.RADIO) View.VISIBLE else View.GONE
        libScroll.visibility = if (t == Tab.LIB) View.VISIBLE else View.GONE
        Tab.values().forEach { k ->
            val on = k == t
            navIcons[k]?.imageTintList = ColorStateList.valueOf(if (on) Ui.fg else Ui.fg3)
            navLabels[k]?.setTextColor(if (on) Ui.fg else Ui.fg3)
        }
        navIcons[Tab.HOME]?.setImageResource(if (t == Tab.HOME) R.drawable.ic_home else R.drawable.ic_home_o)
        topNormal.visibility = if (t == Tab.SEARCH) View.GONE else View.VISIBLE
        topSearch.visibility = if (t == Tab.SEARCH) View.VISIBLE else View.GONE
        when (t) {
            Tab.HOME -> renderHome(false)
            Tab.SEARCH -> {
                if (searchedFor.isEmpty()) renderRecentSearches()
                if (searchedFor.isEmpty()) {
                    searchBox.requestFocus()
                    main.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(searchBox, 0) }, 120)
                }
            }
            Tab.RADIO -> renderRadio()
            Tab.LIB -> renderLib()
        }
    }

    private fun toTop(t: Tab) {
        if (detail != null) {
            closeDetail()
            return
        }
        when (t) {
            Tab.HOME -> homeScroll.smoothScrollTo(0, 0)
            Tab.SEARCH -> searchScroll.smoothScrollTo(0, 0)
            Tab.RADIO -> radioScroll.smoothScrollTo(0, 0)
            Tab.LIB -> libScroll.smoothScrollTo(0, 0)
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(searchBox.windowToken, 0)
        searchBox.clearFocus()
    }

    private fun closeSearch() {
        hideKeyboard()
        selectTab(Tab.HOME)
    }

    // ── 라디오 ──
    /** 방송 칸들 (같은 방송이 '최근'과 방송사 묶음에 함께 있을 수 있음) */
    private val radioTiles = ArrayList<Pair<String, Square>>()
    private var radioKey = ""

    private fun renderRadio() {
        // 맨 위 즐겨찾기 → 최근 들은 방송(즐겨찾기 빼고) → 방송사 묶음
        val favs = Radio.favs()
        val recent = Radio.recent().filter { s -> favs.none { it.id == s.id } }
        // 지금 방송(프로그램) 정보를 필요하면 받음 — 교통방송은 지역마다 따로 받아야 해서 즐겨찾기·최근·듣는 방송만
        val near = (favs + recent).map { it.id }.toHashSet().apply { Mq.current()?.takeIf { Radio.isRadio(it) }?.let { add(Radio.of(it.id)?.id ?: "") } }
        RadioNow.want(Radio.ALL.filter { it.group != Radio.G_TBN || it.id in near }.map { it.id })
        val heard = RadioSong.history().distinctBy { it.key() }
        val key = favs.joinToString(",") { it.id } + "|" + recent.joinToString(",") { it.id } + "|" + Radio.ALL.joinToString(",") { RadioNow.get(it.id)?.title.orEmpty() } +
            "|" + heard.size + heard.firstOrNull()?.key().orEmpty()
        if (key != radioKey || radioBox.childCount == 0) {
            radioKey = key
            radioBox.removeAllViews()
            radioTiles.clear()
            radioBox.addView(Ui.tv(this, "실시간 라디오", 22f, Ui.fg, Ui.title(this)).apply { setPadding(dp(18), dp(10), dp(18), dp(2)) })
            val sub = if (favs.isEmpty()) "☆을 누르면 즐겨찾기 — 맨 위에 모여요" else "누르면 지금 방송을 바로 들어요"
            radioBox.addView(Ui.tv(this, sub, 13f, Ui.fg2).apply { setPadding(dp(18), 0, dp(18), dp(2)) })
            if (favs.isNotEmpty()) {
                radioBox.addView(section("⭐", "즐겨찾기", null, null))
                radioBox.addView(stationGrid(favs.map { Radio.vid(it) }, RADIO_FAV))
            }
            if (recent.isNotEmpty()) {
                radioBox.addView(section("🕘", "최근 들은 방송", null, null))
                radioBox.addView(stationGrid(recent.map { Radio.vid(it) }, "radio:recent"))
            }
            // 라디오에서 나온 곡 (MBC·SBS를 들으면서 나온 곡) — 최근 세 곡, 누르면 그 곡을 찾아 재생
            if (heard.isNotEmpty()) {
                radioBox.addView(section("🎵", "라디오·찾은 곡", "모두 보기") { openDetail(K_ONAIR) })
                val all = RadioSong.vids(heard)
                all.take(3).forEachIndexed { i, v ->
                    val s = heard[i]
                    radioBox.addView(songRow(v, from = K_ONAIR, note = listOfNotNull(RadioSong.where(s), s.prog).joinToString(" · ")) {
                        Mq.tapIn(all, i, K_ONAIR)
                        showNp(true)
                    })
                }
            }
            Radio.GROUPS.forEach { g ->
                radioBox.addView(section(g.substringBefore(' '), g.substringAfter(' '), null, null))
                radioBox.addView(stationGrid(Radio.vids(g), "radio:$g"))
            }
            radioBox.addView(
                Ui.tv(this, "방송사가 웹·앱으로 내보내는 실시간 방송을 그대로 들어요 · 데이터는 1시간에 약 30~60MB · MBC·SBS는 지금 나오는 곡이 저절로 보이고, 다른 방송은 재생 화면의 '곡 찾기'로 찾아요", 12f, Ui.fg3).apply {
                    setPadding(dp(18), dp(20), dp(18), 0)
                    setLineSpacing(0f, 1.3f)
                },
            )
        }
        markRadio()
    }

    /** 방송 칸 세 개씩 (누르면 그 묶음을 재생 목록으로 — ⏮⏭로 옆 방송) */
    private fun stationGrid(l: List<Vid>, src: String): View {
        val grid = Ui.lin(this).apply { setPadding(dp(12), 0, dp(12), dp(2)) }
        l.chunked(3).forEachIndexed { ri, three ->
            val row = Ui.lin(this, false)
            three.forEachIndexed { k, v ->
                val idx = ri * 3 + k
                val b = Ui.lin(this).apply { setPadding(dp(5), dp(4), dp(5), dp(8)) }
                val sq = Square(this)
                val iv = artView(dp(12).toFloat())
                sq.addView(iv, Ui.flp(-1, -1))
                Img.load(iv, Yt.art(v), 240)
                // 오른쪽 위 별: 누르면 즐겨찾기 넣기·빼기 (방송은 틀지 않음)
                val fav = Radio.isFav(v.id)
                val star = ImageView(this).apply {
                    setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_o)
                    imageTintList = ColorStateList.valueOf(if (fav) 0xFFFFD43B.toInt() else 0xE6FFFFFF.toInt())
                    val p = dp(8)
                    setPadding(p, p, p, p)
                    contentDescription = "${v.title} 즐겨찾기 " + if (fav) "빼기" else "추가"
                    Ui.press(this, null, dp(20).toFloat())
                    setOnClickListener { toggleRadioFav(v, src) }
                }
                sq.addView(star, Ui.flp(dp(40), dp(40), Gravity.TOP or Gravity.END))
                b.addView(sq, Ui.lp(-1, -2))
                // 긴 이름은 마지막 낱말 앞에서 줄을 바꿈 ('교통방\n송'처럼 글자 중간에서 끊기지 않게)
                val label = if (v.title.length > 9 && ' ' in v.title) v.title.substringBeforeLast(' ') + "\n" + v.title.substringAfterLast(' ') else v.title
                b.addView(Ui.tv(this, label, 12.5f, Ui.fg, Ui.semi(this), 2).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2).apply { topMargin = dp(6) })
                // 지금 방송 (편성 정보가 있는 방송만)
                RadioNow.get(v.id)?.let { s ->
                    b.addView(Ui.tv(this, s.title, 11.5f, Ui.fg2, null, 1).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2).apply { topMargin = dp(1) })
                }
                Ui.press(b, null, dp(12).toFloat())
                b.contentDescription = "${v.title} 듣기"
                b.setOnClickListener {
                    if (Mq.current()?.id == v.id && playing()) {
                        showNp(true)
                    } else {
                        Mq.start(l, idx, src = src)
                        snack("${v.title} 연결 중…", "📻")
                    }
                }
                // 길게 누르면 메뉴 (즐겨찾기·듣기)
                b.setOnLongClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    stationMenu(v, src) { Mq.start(l, idx, src = src) }
                    true
                }
                radioTiles += v.id to sq
                row.addView(b, Ui.lp(0, -2, 1f))
            }
            repeat(3 - three.size) { row.addView(View(this), Ui.lp(0, 1, 1f)) }
            grid.addView(row)
        }
        return grid
    }

    /** 즐겨찾기 넣기·빼기 — 아래쪽 칸에서 넣었으면 보던 자리를 그대로 (맨 위에 한 줄이 생겨도 화면이 밀리지 않게) */
    private fun toggleRadioFav(v: Vid, src: String) {
        val on = Radio.toggleFav(v.id)
        snack(if (on) "즐겨찾기에 넣었어요 · 라디오 탭 맨 위" else "즐겨찾기에서 뺐어요", "⭐")
        if (tab != Tab.RADIO) return
        val before = radioBox.height
        val keep = src != RADIO_FAV && radioScroll.scrollY > 0
        renderRadio()
        if (keep) radioBox.post {
            val d = radioBox.height - before
            if (d != 0) radioScroll.scrollBy(0, d)
        }
    }

    /** 방송 칸을 길게 누르면 (지금 재생 화면 ⋮ 메뉴와 같은 즐겨찾기) */
    private fun stationMenu(v: Vid, src: String, play: () -> Unit) {
        Sheet.open(this, null) { c, d ->
            val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(4), dp(20), dp(10)) }
            val iv = artView(dp(6).toFloat())
            Img.load(iv, Yt.art(v), 160)
            head.addView(iv, Ui.lp(dp(46), dp(46)))
            val tx = Ui.lin(this).apply { setPadding(dp(12), 0, 0, 0) }
            tx.addView(Ui.tv(this, v.title, 15f, Ui.fg, Ui.semi(this), 2))
            tx.addView(Ui.tv(this, "실시간 · ${v.channel}", 13f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
            head.addView(tx, Ui.lp(0, -2, 1f))
            c.addView(head)
            c.addView(View(this).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
            val fav = Radio.isFav(v.id)
            Sheet.row(this, c, "⭐", if (fav) "즐겨찾기에서 빼기" else "즐겨찾기에 넣기", if (fav) "" else "라디오 탭 맨 위에") {
                d.dismiss()
                toggleRadioFav(v, src)
            }
            if (fav && Radio.favs().firstOrNull()?.id != Radio.of(v.id)?.id) {
                Sheet.row(this, c, "⬆️", "즐겨찾기 맨 앞으로", "오토에서도 맨 앞") {
                    d.dismiss()
                    Radio.favFirst(v.id)
                    renderRadio()
                }
            }
            Sheet.row(this, c, "▶️", "지금 듣기", "") {
                d.dismiss()
                play()
                snack("${v.title} 연결 중…", "📻")
            }
        }
    }

    /** 지금 듣는 방송 칸에 테두리 */
    private fun markRadio() {
        val cur = Mq.current()?.id
        radioTiles.forEach { (id, sq) ->
            val on = id == cur
            if ((sq.foreground != null) != on) {
                sq.foreground = if (!on) null else GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(3), ACC_LIGHT)
                }
            }
        }
    }

    // ── 홈 ──
    private fun homeSig(): String =
        "${Prefs.mKids}|${Prefs.history().firstOrNull()?.id}|${Prefs.history().size}|${Prefs.liked().size}|${Prefs.liked().firstOrNull()?.id}|${Prefs.plists().joinToString(",") { it.id + it.songs.size + it.name }}"

    private fun renderHome(force: Boolean) {
        val sig = homeSig() + "|" + Ai.signedIn()
        if (!force && sig == homeKey && homeBox.childCount > 0) return
        homeKey = sig
        homeBox.removeAllViews()
        if (Prefs.mKids) {
            renderKidsHome()
            return
        }
        // 일반 모드 홈은 동요를 빼고 (아이에게 동요만 틀어 줬어도 일반 모드 추천이 동요로 채워지지 않게 — 보관함은 그대로)
        val hist = KidsRec.notKids(Prefs.history())
        val liked = KidsRec.notKids(Prefs.liked())
        val lists = Prefs.plists()
        // 때에 맞춘 인사 + 바로가기 격자 (스포티파이처럼 자주 가는 곳을 맨 위에 한 번에)
        homeBox.addView(Ui.tv(this, greeting(), 22f, Ui.fg, Ui.title(this)).apply { setPadding(dp(18), dp(10), dp(18), dp(10)) })
        homeBox.addView(findCard())
        homeBox.addView(shortcuts(hist, liked, lists))
        // 빠른 선곡 (지니·유튜브 뮤직처럼 — 누르면 바로)
        val quickBox = Ui.lin(this)
        homeBox.addView(quickBox)
        // AI DJ (ChatGPT)
        homeBox.addView(djCard())
        if (hist.isEmpty() && liked.isEmpty()) {
            homeBox.addView(state("🎧", "듣고 싶은 노래를 찾아보세요", "영상 없이 소리만 받아 가볍고 데이터를 아껴요\n좋아요·플레이리스트는 이 폰에만 저장돼요"))
        }
        // 나를 위한 믹스 · 1년 전 오늘 (들은 기록에서 — 백그라운드로 읽음)
        val mixBox = Ui.lin(this)
        val agoBox = Ui.lin(this)
        homeBox.addView(mixBox)
        if (hist.isNotEmpty()) {
            homeBox.addView(section("🕘", "다시 듣기", "모두 보기") { openDetail(K_RECENT) })
            homeBox.addView(shelf(hist.take(20)) { v -> Mq.start(listOf(v), 0); showNp(true) })
        }
        homeBox.addView(agoBox)
        // 인기 차트 미리 보기 (멜론 · 유튜브 뮤직)
        homeBox.addView(chartPreview())
        if (liked.isNotEmpty()) {
            homeBox.addView(section("❤️", "좋아요 표시한 곡", "모두 보기") { openDetail(K_LIKED) })
            homeBox.addView(shelf(liked.take(20)) { v -> Mq.tapIn(liked, liked.indexOfFirst { it.id == v.id }, K_LIKED); showNp(true) })
        }
        homeBox.addView(section("📂", "내 플레이리스트", "새로 만들기") { newPlist(null) })
        homeBox.addView(plistShelf(lists))
        val seed0 = hist.firstOrNull() ?: liked.firstOrNull()
        Yt.io.execute {
            val seeds = KidsRec.seeds(6).ifEmpty { liked.take(6) }
            val ago = KidsRec.notKids(Plays.yearAgo())
            val qSeed = seeds.firstOrNull() ?: seed0
            val quick = KidsRec.notKids(quickPicks(qSeed))
            main.post {
                if (isDestroyed) return@post
                if (quick.isNotEmpty()) {
                    quickBox.addView(section("⚡", "빠른 선곡", "모두 재생") { Mq.start(quick, 0, false, src = "quick"); showNp(true) })
                    quickBox.addView(quickGrid(quick))
                }
                if (seeds.isNotEmpty()) {
                    mixBox.addView(section("🎛️", "나를 위한 믹스", null, null))
                    mixBox.addView(mixShelf(seeds))
                }
                if (ago.isNotEmpty()) {
                    agoBox.addView(section("📅", "1년 전 오늘 들은 곡", "모두 재생") { Mq.start(ago, 0, false, src = "ago"); showNp(true) })
                    agoBox.addView(shelf(ago.take(20)) { v -> Mq.tapIn(ago, ago.indexOfFirst { it.id == v.id }, "ago"); showNp(true) })
                }
            }
        }
    }

    // ── 키즈 모드 (동요만) ──
    private lateinit var kidsHolder: FrameLayout

    /** 오른쪽 위 '키즈' 단추 — 켜져 있으면 노란 '키즈 모드' */
    private fun updateKidsBtn() {
        kidsHolder.removeAllViews()
        val on = Prefs.mKids
        val bg = if (on) (if (Ui.dark) 0xFF4A3B12.toInt() else 0xFFFFEDB3.toInt()) else Ui.soft
        val fg = if (on) (if (Ui.dark) 0xFFFFD66B.toInt() else 0xFF7A4B00.toInt()) else Ui.fg
        val b = Ui.pill(this, "🧸", if (on) "키즈 모드" else "키즈", bg, fg) {
            if (!Prefs.mKids) setKids(true) else snack("키즈 모드를 끄려면 길게 눌러 주세요", "🧸")
        }
        b.contentDescription = if (on) "키즈 모드 켜짐, 끄려면 길게 누르기" else "키즈 모드 켜기"
        b.setOnLongClickListener {
            if (Prefs.mKids) setKids(false) else setKids(true)
            true
        }
        kidsHolder.addView(b, Ui.flp(-2, -2, Gravity.CENTER_VERTICAL))
    }

    /** 키즈 모드 켜고 끄기 — 홈·차트·검색·보관함·이어 듣기가 함께 바뀜 */
    private fun setKids(on: Boolean) {
        if (Prefs.mKids == on) return
        // 오토 목록·재생 화면 버튼도 함께 바뀜 → 화면은 onKids로
        AutoMusic.setKids(on)
        snack(if (on) "키즈 모드 — 동요만 나와요\n끌 때는 '키즈 모드'를 길게 눌러요" else "키즈 모드를 껐어요", if (on) "🧸" else "🎵")
    }

    /** 키즈 모드가 바뀜 (폰 버튼이든 오토든) → 화면을 맞춤 */
    private var kidsShown: Boolean? = null
    private val onKids: () -> Unit = { runOnUiThread { if (!isDestroyed) applyKids() } }

    private fun applyKids() {
        val on = Prefs.mKids
        if (kidsShown == on) return
        kidsShown = on
        chartKind = Charts.allKey()
        updateKidsBtn()
        searchBox.hint = if (on) "동요 검색" else "노래·가수 검색"
        searchedFor = ""
        searchList.removeAllViews()
        homeKey = ""
        navItems[Tab.RADIO]?.visibility = if (on) View.GONE else View.VISIBLE
        selectTab(Tab.HOME)
        homeScroll.scrollTo(0, 0)
    }

    /** 키즈 모드면 키즈 모드에서 듣고·좋아요·담은 곡만 */
    private fun myHist(): List<Vid> = Prefs.history().let { l -> if (Prefs.mKids) l.filter { Prefs.kidsHas(it.id) } else l }
    private fun myLiked(): List<Vid> = Prefs.liked().let { l -> if (Prefs.mKids) l.filter { Prefs.kidsHas(it.id) } else l }
    private fun myLists(): List<Plist> = Prefs.plists().let { l ->
        if (!Prefs.mKids) l
        else l.filter { p -> Prefs.kidsHas("pl:" + p.id) || (p.songs.isNotEmpty() && p.songs.all { Prefs.kidsHas(it.id) }) }
    }

    private fun kidsGreeting(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (h) {
            in 5..10 -> "동요로 아침을 열어요"
            in 11..17 -> "신나는 동요 시간이에요"
            in 18..20 -> "저녁엔 함께 노래해요"
            else -> "꿀잠 잘 시간이에요"
        }
    }

    /** 키즈 홈: 지금 홈과 같은 짜임 — 바로가기 · 빠른 선곡 · 다시 듣기 · 동요 차트 · 좋아하는 동요 · 동요 추천 · 플레이리스트 */
    private fun renderKidsHome() {
        val hist = myHist()
        val liked = myLiked()
        val lists = myLists()
        homeBox.addView(Ui.tv(this, kidsGreeting(), 22f, Ui.fg, Ui.title(this)).apply { setPadding(dp(18), dp(10), dp(18), dp(2)) })
        homeBox.addView(Ui.tv(this, "키즈 모드 · 동요만 나와요 (끌 때는 위의 '키즈 모드'를 길게)", 12.5f, Ui.fg3).apply { setPadding(dp(18), 0, dp(18), dp(10)) })
        homeBox.addView(findCard())
        val lullaby = KidsRec.SHELVES.last()
        val pinkfong = KidsRec.SHELVES.first()
        val tiles = ArrayList<Tile>()
        tiles += Tile("동요 종합 TOP100", Charts.cached("kall").firstOrNull()?.v, "🏆") { openChart("kall") }
        tiles += Tile("멜론 동요 TOP100", Charts.cached("kmelon").firstOrNull()?.v, "🏆") { openChart("kmelon") }
        if (liked.isNotEmpty()) tiles += Tile("좋아하는 동요", null, "❤️") { openDetail(K_LIKED) }
        if (hist.isNotEmpty()) tiles += Tile("최근 들은 동요", hist.first(), "🕘") { openDetail(K_RECENT) }
        tiles += Tile(pinkfong.title, KidsRec.cached(pinkfong).firstOrNull(), pinkfong.emoji) { playShelf(pinkfong) }
        tiles += Tile(lullaby.title, null, lullaby.emoji) { playShelf(lullaby) }
        lists.take(2).forEach { p -> tiles += Tile(p.name, p.songs.firstOrNull(), "📂") { openDetail(K_PL + p.id) } }
        homeBox.addView(tileGrid(tiles))
        val quickBox = Ui.lin(this)
        homeBox.addView(quickBox)
        if (hist.isNotEmpty()) {
            homeBox.addView(section("🕘", "다시 듣기", "모두 보기") { openDetail(K_RECENT) })
            homeBox.addView(shelf(hist.take(20)) { v -> Mq.start(listOf(v), 0); showNp(true) })
        }
        homeBox.addView(chartPreview())
        if (liked.isNotEmpty()) {
            homeBox.addView(section("❤️", "좋아하는 동요", "모두 보기") { openDetail(K_LIKED) })
            homeBox.addView(shelf(liked.take(20)) { v -> Mq.tapIn(liked, liked.indexOfFirst { it.id == v.id }, K_LIKED); showNp(true) })
        }
        // 동요 추천 (주제별) — 받아 둔 것부터 바로, 없거나 묵은 것은 차례로 받음
        homeBox.addView(Ui.tv(this, "동요 추천", 19f, Ui.fg, Ui.title(this)).apply { setPadding(dp(18), dp(22), dp(18), dp(0)) })
        val boxes = KidsRec.SHELVES.map { sh -> Ui.lin(this).also { b -> homeBox.addView(b); KidsRec.cached(sh).takeIf { it.isNotEmpty() }?.let { fillRec(b, sh, it) } } }
        homeBox.addView(section("📂", "내 플레이리스트", "새로 만들기") { newPlist(null) })
        homeBox.addView(plistShelf(lists))
        Yt.io.execute {
            val quick = Charts.get("kall").take(20).map { it.v }.ifEmpty { KidsRec.get(pinkfong) }
            main.post {
                if (isDestroyed || !Prefs.mKids || quick.isEmpty()) return@post
                quickBox.addView(section("⚡", "빠른 선곡", "모두 재생") { Mq.start(quick, 0, false, src = "quick"); showNp(true) })
                quickBox.addView(quickGrid(quick))
            }
        }
        // 추천은 한 번에 하나씩 (가볍게) — 낮은 우선순위 일꾼에서
        KidsRec.worker.execute {
            KidsRec.SHELVES.forEachIndexed { i, sh ->
                if (isDestroyed || !Prefs.mKids) return@execute
                val before = KidsRec.cached(sh).map { it.id }
                val l = KidsRec.get(sh)
                if (l.isNotEmpty() && l.map { it.id } != before) main.post { if (!isDestroyed && Prefs.mKids) fillRec(boxes[i], sh, l) }
            }
        }
    }

    private fun fillRec(box: LinearLayout, sh: KidsRec.Shelf, l: List<Vid>) {
        box.removeAllViews()
        box.addView(section(sh.emoji, sh.title, "모두 재생") { Mq.start(l, 0, false, src = "kids:" + sh.q); showNp(true) })
        box.addView(shelf(l) { v -> Mq.tapIn(l, l.indexOfFirst { it.id == v.id }, "kids:" + sh.q); showNp(true) })
    }

    /** 주제 하나 바로 재생 (받아 둔 게 없으면 받은 뒤) */
    private fun playShelf(sh: KidsRec.Shelf) {
        val c = KidsRec.cached(sh)
        if (c.isNotEmpty()) {
            Mq.start(c, 0, false, src = "kids:" + sh.q)
            showNp(true)
            return
        }
        snack("${sh.title} 불러오는 중…", sh.emoji)
        Yt.io.execute {
            val l = KidsRec.get(sh)
            main.post {
                if (isDestroyed) return@post
                if (l.isEmpty()) snack("지금은 불러오지 못했어요", "📡")
                else {
                    Mq.start(l, 0, false, src = "kids:" + sh.q)
                    showNp(true)
                }
            }
        }
    }

    private fun greeting(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (h) {
            in 5..10 -> "좋은 아침이에요"
            in 11..16 -> "좋은 오후예요"
            in 17..21 -> "좋은 저녁이에요"
            else -> "편안한 밤 보내세요"
        }
    }

    private class Tile(val name: String, val art: Vid?, val emoji: String, val open: () -> Unit)

    /** 바로가기 격자 (두 칸씩, 최대 8개) */
    private fun shortcuts(hist: List<Vid>, liked: List<Vid>, lists: List<Plist>): View {
        val tiles = ArrayList<Tile>()
        if (liked.isNotEmpty()) tiles += Tile("좋아요 표시한 곡", null, "❤️") { openDetail(K_LIKED) }
        if (hist.isNotEmpty()) tiles += Tile("최근 들은 곡", hist.first(), "🕘") { openDetail(K_RECENT) }
        tiles += Tile("깃털 종합 TOP100", Charts.cached("all").firstOrNull()?.v, "🏆") { openChart("all") }
        tiles += Tile("멜론 TOP100", Charts.cached("melon").firstOrNull()?.v, "🏆") { openChart("melon") }
        lists.take(3).forEach { p -> tiles += Tile(p.name, p.songs.firstOrNull(), "📂") { openDetail(K_PL + p.id) } }
        tiles += Tile("내 음악 결산", null, "📊") { openStats() }
        return tileGrid(tiles)
    }

    private fun tileGrid(tiles: List<Tile>): View {
        val grid = Ui.lin(this).apply { setPadding(dp(16), 0, dp(16), dp(4)) }
        tiles.take(8).chunked(2).forEach { pair ->
            val row = Ui.lin(this, false)
            pair.forEachIndexed { i, t ->
                val b = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
                val sz = dp(52)
                if (t.art != null) {
                    val iv = artView(dp(8).toFloat())
                    Img.load(iv, Yt.art(t.art), 160)
                    b.addView(iv, Ui.lp(sz, sz))
                } else {
                    val box = Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(if (Ui.dark) 0xFF2A2A2A.toInt() else 0xFFE9E3FF.toInt(), dp(8).toFloat()) }
                    box.addView(Ui.emo(this, t.emoji, 22f))
                    b.addView(box, Ui.lp(sz, sz))
                }
                b.addView(Ui.tv(this, t.name, 13f, Ui.fg, Ui.semi(this), 2).apply { setPadding(dp(10), 0, dp(8), 0) }, Ui.lp(0, -2, 1f))
                Ui.press(b, Ui.rect(Ui.soft, dp(8).toFloat()), dp(8).toFloat())
                b.setOnClickListener { t.open() }
                row.addView(b, Ui.lp(0, sz, 1f).apply { if (i == 0) marginEnd = dp(8) })
            }
            if (pair.size == 1) row.addView(View(this), Ui.lp(0, 1, 1f).apply { marginStart = dp(8) })
            grid.addView(row, Ui.lp(-1, -2).apply { bottomMargin = dp(8) })
        }
        return grid
    }

    /** 빠른 선곡: 많이 들은 곡으로 만든 믹스 (6시간 기억) — 들은 게 없으면 멜론 차트 — 백그라운드에서만 */
    private fun quickPicks(seed: Vid?): List<Vid> {
        if (seed == null) return Charts.get("all").ifEmpty { Charts.get("melon") }.take(20).map { it.v }
        val saved = Prefs.str("m_quick")
        try {
            if (saved.isNotEmpty()) {
                val j = org.json.JSONObject(saved)
                if (j.optString("seed") == seed.id && System.currentTimeMillis() - j.optLong("at") < 6 * 3_600_000L) {
                    val a = j.getJSONArray("l")
                    val l = (0 until a.length()).mapNotNull { Vid.of(a.getJSONObject(it)) }
                    if (l.isNotEmpty()) return l
                }
            }
        } catch (_: Throwable) {
        }
        val real = Resolve.find(seed) ?: return emptyList()
        val l = KidsRec.notKids(Yt.mix(real.id)).take(20)
        if (l.isNotEmpty()) {
            val a = org.json.JSONArray()
            l.forEach { a.put(it.json()) }
            Prefs.putStr("m_quick", org.json.JSONObject().put("seed", seed.id).put("at", System.currentTimeMillis()).put("l", a).toString())
        }
        return l
    }

    /** 네 줄씩 묶어 옆으로 넘기는 곡 목록 */
    private fun quickGrid(l: List<Vid>): View {
        val row = Ui.lin(this, false).apply { setPadding(dp(8), 0, dp(8), 0) }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val colW = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        l.chunked(4).forEachIndexed { ci, chunk ->
            val col = Ui.lin(this)
            chunk.forEachIndexed { k, v ->
                val idx = ci * 4 + k
                val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(8), dp(5), dp(4), dp(5)) }
                val iv = artView(dp(6).toFloat())
                Img.load(iv, Yt.art(v), 160)
                r.addView(iv, Ui.lp(dp(46), dp(46)))
                val tx = Ui.lin(this).apply { setPadding(dp(10), 0, dp(4), 0) }
                tx.addView(Ui.tv(this, v.title, 14f, Ui.fg, Ui.semi(this), 1))
                tx.addView(Ui.tv(this, v.channel, 12f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
                r.addView(tx, Ui.lp(0, -2, 1f))
                r.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg3, 36, 9, "더 보기") { songMenu(v, null) })
                Ui.press(r, null, dp(8).toFloat())
                r.setOnClickListener {
                    Mq.tapIn(l, idx, "quick")
                    showNp(true)
                }
                col.addView(r)
            }
            row.addView(col, Ui.lp(colW, -2))
        }
        return hs
    }

    /** 곡 하나로 만드는 믹스 카드 (누르면 그 곡 + 비슷한 곡) */
    private fun mixShelf(seeds: List<Vid>): View {
        val row = Ui.lin(this, false).apply { setPadding(dp(16), 0, dp(8), 0) }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val w = dp(136)
        seeds.forEach { v ->
            val b = Ui.lin(this)
            val f = FrameLayout(this)
            val iv = artView(dp(10).toFloat())
            Img.load(iv, Yt.art(v), 360)
            f.addView(iv, Ui.flp(-1, -1))
            // 보라 띠: '믹스'임을 알 수 있게
            f.addView(Ui.tv(this, "MIX", 11f, Color.WHITE, Ui.title(this)).apply {
                background = Ui.rect(ACC, dp(6).toFloat())
                setPadding(dp(7), dp(2), dp(7), dp(2))
            }, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(8), 0, 0, dp(8)) })
            b.addView(f, Ui.lp(w, w))
            // 채널 이름의 [IU Official]·- Topic 같은 군더더기는 빼고 가수 이름만
            val artist = v.channel.replace(Regex("\\s*[\\[(][^\\])]*[\\])]"), "").replace(" - Topic", "").trim().ifEmpty { v.title }
            b.addView(Ui.tv(this, "$artist 믹스", 13.5f, Ui.fg, Ui.semi(this), 1), Ui.lp(w, -2).apply { topMargin = dp(8) })
            b.addView(Ui.tv(this, "'${v.title}'와 비슷한 곡", 12f, Ui.fg2, null, 1), Ui.lp(w, -2).apply { topMargin = dp(3) })
            Ui.press(b, null, dp(10).toFloat())
            b.setOnClickListener {
                Mq.mix(v)
                showNp(true)
            }
            row.addView(b, Ui.lp(w, -2).apply { marginEnd = dp(12) })
        }
        return hs
    }

    // ── AI DJ ──
    private var djBusy = false

    // ── 이 음악 뭐지? (주변에서 들리는 음악 찾기) ──
    private var findSheet: android.app.Dialog? = null

    /** 메인 화면 맨 위 '이 음악 뭐지?' 버튼 */
    private fun findCard(): View {
        val b = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
        b.addView(ImageView(this).apply { setImageResource(R.drawable.ic_mic) }, Ui.lp(dp(28), dp(28)).apply { marginEnd = dp(10) })
        val tx = Ui.lin(this)
        tx.addView(Ui.tv(this, "이 음악 뭐지?", 17f, Color.WHITE, Ui.title(this), 1))
        tx.addView(Ui.tv(this, "주변에서 들리는 음악 찾기", 12.5f, 0xDDFFFFFF.toInt(), null, 1), Ui.lp(-1, -2).apply { topMargin = dp(2) })
        b.addView(tx, Ui.lp(0, -2, 1f))
        b.addView(Ui.tv(this, "음악 찾기", 13.5f, ACC, Ui.semi(this), 1).apply {
            gravity = Gravity.CENTER
            background = Ui.rect(Color.WHITE, dp(17).toFloat())
            setPadding(dp(14), 0, dp(14), 0)
        }, Ui.lp(-2, dp(34)).apply { marginStart = dp(8) })
        b.contentDescription = "이 음악 뭐지? 음악 찾기"
        Ui.press(b, Ui.rect(ACC, dp(16).toFloat()), dp(16).toFloat())
        b.setOnClickListener { findAround() }
        return FrameLayout(this).apply {
            setPadding(dp(16), 0, dp(16), dp(12))
            addView(b, Ui.flp(-1, -2))
        }
    }

    private fun findAround() {
        if (findSheet != null) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        // 이 앱에서 나는 소리를 찾지 않게 잠깐 멈췄다가, 그냥 닫으면 이어서 틂
        val pl = Hub.peek()
        val resume = pl?.playWhenReady == true && pl.playbackState != Player.STATE_IDLE && pl.playbackState != Player.STATE_ENDED
        if (resume) pl?.pause()
        var keep = false
        var finder: MicFinder? = null
        val sheet = Sheet.open(this, null) { c, d ->
            val body = Ui.lin(this, true, Gravity.CENTER_HORIZONTAL).apply { setPadding(dp(20), dp(10), dp(20), dp(10)) }
            c.addView(body, Ui.lp(-1, -2))

            fun button(label: String, main: Boolean, onClick: () -> Unit) = Ui.tv(this, label, 15f, if (main) Color.WHITE else Ui.fg, Ui.semi(this), 1).apply {
                gravity = Gravity.CENTER
                Ui.press(this, Ui.rect(if (main) ACC else Ui.soft, dp(23).toFloat()), dp(23).toFloat())
                setOnClickListener { onClick() }
            }

            fun listen() {
                body.removeAllViews()
                val ring = View(this).apply { background = Ui.oval(ACC); alpha = 0.25f }
                val stage = FrameLayout(this)
                stage.addView(ring, Ui.flp(dp(96), dp(96), Gravity.CENTER))
                stage.addView(ImageView(this).apply { setImageResource(R.drawable.ic_mic); setPadding(dp(26), dp(26), dp(26), dp(26)); background = Ui.oval(ACC) }, Ui.flp(dp(96), dp(96), Gravity.CENTER))
                body.addView(stage, Ui.lp(-1, dp(190)))
                body.addView(Ui.tv(this, "듣고 있어요…", 19f, Ui.fg, Ui.title(this), 1).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2))
                body.addView(Ui.tv(this, "소리 나는 쪽으로 폰을 가까이 대 주세요", 13.5f, Ui.fg2).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2).apply { topMargin = dp(6) })
                body.addView(button("그만", false) { d.dismiss() }, Ui.lp(-1, dp(46)).apply { topMargin = dp(20) })
                finder?.stop()
                finder = MicFinder(applicationContext, object : MicFinder.Callback {
                    override fun level(v: Float) {
                        val s = 1.1f + v * 0.85f
                        ring.animate().scaleX(s).scaleY(s).setDuration(110).start()
                    }

                    override fun found(h: SongFinder.Hit) {
                        RadioSong.heardAround(h)
                        val v = Resolve.song(h.title, h.artist, h.image.orEmpty())
                        body.removeAllViews()
                        val art = ImageView(this@MusicActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                        Ui.clip(art, dp(14).toFloat())
                        Img.load(art, h.image)
                        body.addView(art, Ui.lp(dp(170), dp(170)).apply { topMargin = dp(6) })
                        body.addView(Ui.tv(this@MusicActivity, h.title, 20f, Ui.fg, Ui.title(this@MusicActivity), 2).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2).apply { topMargin = dp(16) })
                        body.addView(Ui.tv(this@MusicActivity, h.artist, 15f, Ui.fg2, null, 1).apply { gravity = Gravity.CENTER }, Ui.lp(-1, -2).apply { topMargin = dp(4) })
                        body.addView(button("재생", true) {
                            keep = true
                            d.dismiss()
                            Mq.start(listOf(v), 0)
                            showNp(true)
                        }, Ui.lp(-1, dp(46)).apply { topMargin = dp(18) })
                        val row = Ui.lin(this@MusicActivity, false)
                        row.addView(button("담기", false) {
                            d.dismiss()
                            pickPlist(v)
                        }, Ui.lp(0, dp(46), 1f).apply { marginEnd = dp(8) })
                        row.addView(button("찾은 곡", false) {
                            d.dismiss()
                            openDetail(K_ONAIR)
                        }, Ui.lp(0, dp(46), 1f).apply { marginEnd = dp(8) })
                        row.addView(button("다시 찾기", false) { listen() }, Ui.lp(0, dp(46), 1f))
                        body.addView(row, Ui.lp(-1, -2).apply { topMargin = dp(8) })
                    }

                    override fun failed(msg: String) {
                        body.removeAllViews()
                        body.addView(Ui.emo(this@MusicActivity, "🎵", 44f), Ui.lp(-1, -2).apply { topMargin = dp(18) })
                        body.addView(Ui.tv(this@MusicActivity, msg, 15.5f, Ui.fg).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f) }, Ui.lp(-1, -2).apply { topMargin = dp(14) })
                        body.addView(button("다시 찾기", true) { listen() }, Ui.lp(-1, dp(46)).apply { topMargin = dp(22) })
                        body.addView(button("닫기", false) { d.dismiss() }, Ui.lp(-1, dp(46)).apply { topMargin = dp(8) })
                    }
                }).also { it.start() }
            }
            listen()
        }
        findSheet = sheet
        sheet.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sheet.setOnDismissListener {
            finder?.stop()
            findSheet = null
            if (resume && !keep) Hub.peek()?.play()
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != REQ_MIC || results.isEmpty()) return
        if (results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            findAround()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("주변 음악을 찾으려면 마이크 권한이 필요해요.\n'이 음악 뭐지?'를 누른 동안만 들어요.")
            .setPositiveButton("설정 열기") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun djCard(): View {
        val card = Ui.lin(this).apply {
            background = Ui.rect(if (Ui.dark) 0xFF231C3A.toInt() else 0xFFF3F0FF.toInt(), dp(16).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
        head.addView(Ui.emo(this, "🎧", 20f), Ui.lp(-2, -2).apply { marginEnd = dp(8) })
        val htx = Ui.lin(this)
        htx.addView(Ui.tv(this, "AI DJ", 17f, Ui.fg, Ui.title(this)))
        htx.addView(Ui.tv(this, if (Ai.signedIn()) "기분이나 상황을 말하면 노래 20곡을 골라 틀어요" else "본인 ChatGPT 계정으로 노래를 골라요", 12f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(2) })
        head.addView(htx, Ui.lp(0, -2, 1f))
        card.addView(head)
        if (!Ai.signedIn()) {
            // 로그인 전에는 한 줄로 (홈을 덜 차지하게)
            val btn = Ui.lin(this, false, Gravity.CENTER).apply { setPadding(dp(14), 0, dp(14), 0) }
            btn.addView(Ui.tv(this, "ChatGPT로 계속하기", 13f, Color.WHITE, Ui.semi(this)))
            Ui.press(btn, Ui.rect(0xFF000000.toInt(), dp(18).toFloat()), dp(18).toFloat())
            btn.setOnClickListener { aiLogin() }
            head.addView(btn, Ui.lp(-2, dp(36)).apply { marginStart = dp(8) })
        } else {
            val row = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
            val box = EditText(this).apply {
                hint = "예: 비 오는 날 퇴근길에 듣기 좋은 노래"
                setHintTextColor(Ui.fg3)
                setTextColor(Ui.fg)
                textSize = 14.5f
                typeface = Ui.reg(this@MusicActivity)
                setSingleLine(true)
                imeOptions = EditorInfo.IME_ACTION_GO
                background = Ui.rect(Ui.bg, dp(20).toFloat())
                setPadding(dp(14), 0, dp(14), 0)
            }
            box.setOnEditorActionListener { _, _, ev ->
                if (ev == null || ev.action == KeyEvent.ACTION_DOWN) askDj(box.text.toString())
                true
            }
            row.addView(box, Ui.lp(0, dp(42), 1f))
            val go = Ui.tv(this, "틀기", 14.5f, Color.WHITE, Ui.semi(this)).apply {
                gravity = Gravity.CENTER
                Ui.press(this, Ui.rect(ACC, dp(21).toFloat()), dp(21).toFloat())
                setOnClickListener { askDj(box.text.toString()) }
            }
            row.addView(go, Ui.lp(dp(64), dp(42)).apply { marginStart = dp(8) })
            card.addView(row, Ui.lp(-1, -2).apply { topMargin = dp(12) })
            val chips = Ui.lin(this, false).apply { setPadding(0, dp(10), 0, 0) }
            listOf("☔" to "비 오는 날 감성", "🚗" to "퇴근길 신나게", "📚" to "집중할 때 잔잔하게", "📼" to "90년대 발라드", "🌙" to "잠들기 전").forEach { (e, t) ->
                chips.addView(Ui.pill(this, e, t) { askDj(t) }, pillLp())
            }
            card.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        }
        val wrap = FrameLayout(this).apply { setPadding(dp(16), dp(10), dp(16), dp(2)) }
        wrap.addView(card, Ui.flp(-1, -2))
        return wrap
    }

    private fun aiLogin() {
        snack("브라우저에서 ChatGPT에 로그인하고 허락을 눌러 주세요", "🎧")
        Ai.login(this) { ok, msg ->
            snack(msg, if (ok) "🎧" else "⚠️")
            renderHome(true)
        }
    }

    private fun askDj(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) {
            snack("듣고 싶은 분위기를 적어 주세요", "🎧")
            return
        }
        if (djBusy) return
        djBusy = true
        hideKeyboard()
        snack("AI DJ가 노래를 고르는 중이에요…", "🎧")
        Yt.io.execute {
            val r: Any = try {
                Ai.dj(q, KidsRec.artists())
            } catch (e: Ai.AiError) {
                e.message ?: "AI DJ가 답하지 못했어요"
            } catch (_: Throwable) {
                "AI DJ가 답하지 못했어요"
            }
            main.post {
                djBusy = false
                if (isDestroyed) return@post
                if (r is Ai.Mix) {
                    Mq.start(Taste.filter(r.songs).ifEmpty { r.songs }, 0, shuffleOn = false, src = "ai")
                    showNp(true)
                    snack(r.title + (if (r.comment.isNotBlank()) " — ${r.comment}" else ""), "🎧")
                } else {
                    snack(r.toString(), "⚠️")
                    if (!Ai.signedIn()) renderHome(true)
                }
            }
        }
    }

    // ── 인기 차트 ──
    private var chartKind = "all"

    /** 차트 고르는 칩 (가로로 밀어서) */
    private fun chartPills(kind: String, padTop: Int, pick: (String) -> Unit): View {
        val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val row = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), padTop, dp(8), dp(6)) }
        var sel: View? = null
        Charts.kinds().forEach { k ->
            val pill = Ui.pill(this, null, k.name, if (k.key == kind) Ui.blueSoft else Ui.soft) { if (k.key != kind) pick(k.key) }
            pill.contentDescription = k.name + " 차트"
            if (k.key == kind) sel = pill
            row.addView(pill, pillLp())
        }
        hs.addView(row)
        // 고른 칩이 보이게
        sel?.let { v -> hs.post { hs.scrollTo(maxOf(0, v.left - dp(40)), 0) } }
        return hs
    }

    /** 종합차트 곡 아래 줄: 차트별 순위 */
    private fun ranksNote(e: Charts.Entry): String? {
        if (e.ranks.isEmpty()) return null
        val short = mapOf("melon" to "멜론", "genie" to "지니", "bugs" to "벅스", "flo" to "FLO", "spotify" to "스포티파이", "apple" to "애플", "youtube" to "유튜브")
        return Charts.SOURCES.filter { e.ranks.containsKey(it) }.joinToString(" · ") { "${short[it]}${e.ranks[it]}" }
    }

    private fun chartPreview(): View {
        val box = Ui.lin(this)
        if (Charts.kinds().none { it.key == chartKind }) chartKind = Charts.allKey()
        box.addView(section("🏆", if (Prefs.mKids) "동요 차트 TOP100" else "인기 차트 TOP100", "모두 보기") { openChart(chartKind) })
        val tabs = android.widget.FrameLayout(this)
        val list = Ui.lin(this)
        fun load(kind: String) {
            chartKind = kind
            tabs.removeAllViews()
            tabs.addView(chartPills(kind, 0) { load(it) })
            list.removeAllViews()
            val cached = Charts.cached(kind)
            if (cached.isNotEmpty()) fillChart(list, cached.take(5), cached, kind)
            else list.addView(Ui.tv(this, loadingText(kind), 13.5f, Ui.fg3).apply { setPadding(dp(20), dp(10), dp(20), dp(10)) })
            Yt.io.execute {
                val l = Charts.get(kind)
                main.post {
                    if (isDestroyed || chartKind != kind) return@post
                    list.removeAllViews()
                    if (l.isEmpty()) {
                        list.addView(Ui.tv(this, "지금은 차트를 불러오지 못했어요", 13.5f, Ui.fg3).apply { setPadding(dp(20), dp(10), dp(20), dp(10)) })
                    } else {
                        fillChart(list, l.take(5), l, kind)
                    }
                }
            }
        }
        load(chartKind)
        box.addView(tabs)
        box.addView(list)
        return box
    }

    private fun fillChart(host: LinearLayout, show: List<Charts.Entry>, all: List<Charts.Entry>, kind: String) {
        val songs = all.map { it.v }
        show.forEach { e ->
            host.addView(songRow(e.v, rank = e.rank, from = null, change = e.change, note = ranksNote(e)) {
                Mq.tapIn(songs, all.indexOf(e), "chart:$kind")
                showNp(true)
            })
        }
    }

    /** 차트 TOP100 전체 */
    private fun openChart(kind: String) {
        chartKind = kind
        val (sc, box) = pushPage("chart:$kind")
        val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(2), dp(20), dp(6)) }
        head.addView(Ui.emo(this, "🏆", 26f), Ui.lp(-2, -2).apply { marginEnd = dp(10) })
        val tx = Ui.lin(this)
        tx.addView(Ui.tv(this, Charts.name(kind) + " TOP100", 21f, Ui.fg, Ui.title(this)))
        tx.addView(Ui.tv(this, Charts.about(kind), 12.5f, Ui.fg2), Ui.lp(-1, -2).apply { topMargin = dp(4) })
        head.addView(tx, Ui.lp(0, -2, 1f))
        if (kind == "all" || kind == "kall") head.addView(Ui.tv(this, "순위 매기는 법", 13f, ACC, Ui.semi(this)).apply {
            setPadding(dp(10), dp(8), dp(4), dp(8))
            setOnClickListener { chartHow(kind) }
        })
        box.addView(head)
        // 기준 시각 · 받은 때 + ↻ 새로 받기
        val stampRow = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), 0, dp(10), dp(4)) }
        val stampTv = Ui.tv(this, Charts.stamp(kind), 12f, Ui.fg3).apply { setLineSpacing(0f, 1.2f) }
        stampRow.addView(stampTv, Ui.lp(0, -2, 1f))
        val refresh = Ui.tv(this, "↻ 새로 받기", 13f, ACC, Ui.semi(this)).apply {
            setPadding(dp(10), dp(8), dp(8), dp(8))
            contentDescription = "차트 새로 받기"
        }
        stampRow.addView(refresh)
        box.addView(stampRow)
        box.addView(chartPills(kind, dp(2)) { if (it != kind) openChart(it) })
        val btns = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(2), dp(16), dp(8)) }
        val list = Ui.lin(this)
        box.addView(btns)
        box.addView(list)
        fun show(l: List<Charts.Entry>) {
            list.removeAllViews()
            btns.removeAllViews()
            if (l.isEmpty()) {
                list.addView(state("📡", "차트를 불러오지 못했어요", if (kind == "bugs") "벅스는 해외 인터넷에서는 막혀 있어요" else "잠시 뒤에 다시 열어 주세요"))
                return
            }
            val songs = l.map { it.v }
            btns.addView(bigBtn("▶", "1위부터 재생", true) { Mq.start(songs, 0, false, src = "chart:$kind"); showNp(true) }, Ui.lp(0, dp(46), 1f).apply { marginEnd = dp(8) })
            btns.addView(bigBtn("🔀", "셔플", false) { Mq.start(songs, -1, true, src = "chart:$kind"); showNp(true) }, Ui.lp(0, dp(46), 1f))
            Fill.list(list, l, 15, 15) { e ->
                songRow(e.v, rank = e.rank, from = null, change = e.change, note = ranksNote(e)) {
                    Mq.tapIn(songs, l.indexOf(e), "chart:$kind")
                    showNp(true)
                }
            }
        }
        val cached = Charts.cached(kind)
        if (cached.isNotEmpty()) show(cached) else list.addView(Ui.tv(this, loadingText(kind), 14f, Ui.fg3).apply { setPadding(dp(20), dp(14), dp(20), dp(14)) })
        var busy = true
        refresh.alpha = 0.4f
        Yt.io.execute {
            val l = Charts.get(kind)
            main.post {
                if (isDestroyed || detail !== sc) return@post
                busy = false
                refresh.alpha = 1f
                stampTv.text = Charts.stamp(kind)
                if (l !== cached) show(l)
            }
        }
        refresh.setOnClickListener {
            if (busy) return@setOnClickListener
            busy = true
            refresh.text = "받는 중…"
            val before = Charts.cached(kind).map { it.v.title + "|" + it.v.channel }
            Yt.io.execute {
                val l = Charts.get(kind, force = true)
                main.post {
                    if (isDestroyed || detail !== sc) return@post
                    busy = false
                    refresh.text = "↻ 새로 받기"
                    stampTv.text = Charts.stamp(kind)
                    when {
                        l.isEmpty() -> snack("지금은 차트를 받지 못했어요", "📡")
                        l.map { it.v.title + "|" + it.v.channel } == before ->
                            snack("아직 새 순위가 없어요" + ChartClock.nextText(kind).let { if (it.isEmpty()) "" else " · $it" }, "🕒")
                        else -> {
                            show(l)
                            snack("새 순위로 바꿨어요", "🏆")
                        }
                    }
                }
            }
        }
    }

    /** 깃털 종합 순위 매기는 법 */
    private fun loadingText(kind: String) = when (kind) {
        "all" -> "7개 차트를 모으는 중…"
        "kall" -> "동요 차트를 모으는 중…"
        else -> "불러오는 중…"
    }

    private fun chartHow(kind: String) {
        val kids = kind == "kall"
        Sheet.open(this, "${Charts.name(kind)} TOP100 · 순위 매기는 법") { c, _ ->
            fun para(t: String, size: Float = 13.5f, col: Int = Ui.fg2) =
                c.addView(Ui.tv(this, t, size, col).apply { setPadding(dp(20), dp(6), dp(20), dp(6)); setLineSpacing(0f, 1.25f) })
            para("① 차트마다 순위를 점수로 바꿔요\n1위 100점 · 2위 73점 · 10위 35점 · 50위 17점 · 100위 13점\n(순위가 2배 내려가면 27% 줄어요 — 스포티파이 한국 일간 재생 수가 실제로 이렇게 줄어요)")
            para("② 차트마다 이용자 수만큼 무게를 줘요 (월간 이용자, 와이즈앱·리테일 2026년 10월)")
            val users = if (kids) Match.USERS.filterKeys { it == "melon" || it == "genie" } else Match.USERS
            if (kids) para("   멜론 '어린이/태교' · 지니 '동요/태교' 일간 차트를 써요", 13f, Ui.fg)
            val total = users.values.sum()
            users.forEach { (k, u) ->
                para("   ${Charts.name(k)} ${u.toInt()}만 명 → ${"%.1f".format(u / total * 100)}%" + if (k in setOf("flo", "apple", "bugs")) " (추정)" else "", 13f, Ui.fg)
            }
            para("③ 같은 곡끼리 묶어 더해요\n제목·가수가 한글/영어로 달라도 같은 곡으로 봐요 (예: 체포하겠어 = You're Under Arrest)\n종합 점수 = Σ(무게 × 순위 점수) — 모든 차트 1위면 100점")
            para("④ 차트가 하나라도 새로 오면 폰에서 다시 셈해요 (인터넷 안 씀)")
            Charts.stamp(kind).takeIf { it.isNotEmpty() }?.let { para("   지금 넣은 차트: $it", 13f, Ui.fg) }
            para("못 불러온 차트는 빼고 나머지 무게로 다시 나눠요. 이용자 수로 매긴 추정이라 실제 재생 수와는 달라요.", 12f, Ui.fg3)
        }
    }

    // ── 내 음악 결산 ──
    private fun openStats() {
        val (sc, box) = pushPage("stats")
        val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(2), dp(20), dp(10)) }
        head.addView(Ui.emo(this, "📊", 26f), Ui.lp(-2, -2).apply { marginEnd = dp(10) })
        val tx = Ui.lin(this)
        tx.addView(Ui.tv(this, "내 음악 결산", 21f, Ui.fg, Ui.title(this)))
        tx.addView(Ui.tv(this, "30초 넘게 들은 곡만 세요 · 이 폰에만 저장", 12.5f, Ui.fg2), Ui.lp(-1, -2).apply { topMargin = dp(4) })
        head.addView(tx, Ui.lp(0, -2, 1f))
        box.addView(head)
        val body = Ui.lin(this)
        body.addView(Ui.tv(this, "세는 중…", 14f, Ui.fg3).apply { setPadding(dp(20), dp(14), dp(20), dp(14)) })
        box.addView(body)
        Yt.io.execute {
            val c = java.util.Calendar.getInstance()
            val today = Plays.day(c)
            val y = c.get(java.util.Calendar.YEAR)
            val m = c.get(java.util.Calendar.MONTH) + 1
            val thisMonth = Plays.top(y * 10000 + m * 100 + 1, today, 30)
            val pc = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, -1) }
            val py = pc.get(java.util.Calendar.YEAR)
            val pm = pc.get(java.util.Calendar.MONTH) + 1
            val lastMonth = Plays.top(py * 10000 + pm * 100 + 1, py * 10000 + pm * 100 + 31, 30)
            val year = Plays.top(y * 10000 + 101, today, 50)
            val ago = Plays.yearAgo()
            main.post {
                if (isDestroyed || detail !== sc) return@post
                body.removeAllViews()
                if (thisMonth.isEmpty() && lastMonth.isEmpty() && year.isEmpty() && ago.isEmpty()) {
                    body.addView(state("🎵", "아직 들은 기록이 없어요", "노래를 30초 넘게 들으면 여기에 쌓여요"))
                    return@post
                }
                fun block(emoji: String, title: String, l: List<Plays.Count>, src: String) {
                    if (l.isEmpty()) return
                    val songs = l.map { it.v }
                    body.addView(section(emoji, title, "모두 재생") { Mq.start(songs, 0, false, src = src); showNp(true) })
                    l.take(10).forEachIndexed { i, x ->
                        body.addView(songRow(x.v, rank = i + 1, from = null, change = "${x.n}번") { Mq.tapIn(songs, i, src); showNp(true) })
                    }
                }
                block("🗓️", "${m}월에 많이 들은 곡", thisMonth, "stats:m")
                block("⏪", "${pm}월에 많이 들은 곡", lastMonth, "stats:pm")
                block("🏅", "${y}년 많이 들은 곡", year, "stats:y")
                if (ago.isNotEmpty()) {
                    body.addView(section("📅", "1년 전 오늘 들은 곡", "모두 재생") { Mq.start(ago, 0, false, src = "ago"); showNp(true) })
                    ago.take(10).forEachIndexed { i, v -> body.addView(songRow(v, from = null) { Mq.tapIn(ago, i, "ago"); showNp(true) }) }
                }
            }
        }
    }

    private fun pillLp() = Ui.lp(-2, dp(36)).apply { marginEnd = dp(8) }

    private fun section(emoji: String, title: String, action: String?, onAction: (() -> Unit)?): LinearLayout {
        val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(18), dp(22), dp(10), dp(10)) }
        r.addView(Ui.emo(this, emoji, 18f), Ui.lp(-2, -2).apply { marginEnd = dp(8) })
        r.addView(Ui.tv(this, title, 19f, Ui.fg, Ui.title(this), 1), Ui.lp(0, -2, 1f))
        if (action != null && onAction != null) {
            r.addView(Ui.tv(this, action, 13.5f, Ui.fg2, Ui.semi(this)).apply {
                setPadding(dp(10), dp(6), dp(10), dp(6))
                Ui.press(this, null, dp(14).toFloat())
                setOnClickListener { onAction() }
            })
        }
        return r
    }

    private fun state(emoji: String, title: String, sub: String): View {
        val b = Ui.lin(this, true, Gravity.CENTER_HORIZONTAL).apply { setPadding(dp(24), dp(36), dp(24), dp(20)) }
        b.addView(Ui.emo(this, emoji, 44f))
        b.addView(Ui.tv(this, title, 17f, Ui.fg, Ui.title(this)).apply { gravity = Gravity.CENTER }, Ui.lp(-2, -2).apply { topMargin = dp(12) })
        b.addView(Ui.tv(this, sub, 13.5f, Ui.fg2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f) }, Ui.lp(-2, -2).apply { topMargin = dp(8) })
        return b
    }

    /** 가로로 넘기는 앨범아트 카드 */
    private fun shelf(l: List<Vid>, open: (Vid) -> Unit): View {
        val row = Ui.lin(this, false).apply { setPadding(dp(16), 0, dp(8), 0) }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        Fill.list(row, l, 4, 4) { v -> card(v) { open(v) } }
        return hs
    }

    private fun card(v: Vid, onClick: () -> Unit): View {
        val w = dp(136)
        val b = Ui.lin(this).apply { setPadding(0, 0, 0, dp(4)) }
        val iv = artView(dp(10).toFloat())
        b.addView(iv, Ui.lp(w, w))
        Img.load(iv, Yt.art(v), 360)
        b.addView(Ui.tv(this, v.title, 13.5f, Ui.fg, Ui.semi(this), 2), Ui.lp(w, -2).apply { topMargin = dp(8) })
        b.addView(Ui.tv(this, v.channel, 12f, Ui.fg2, null, 1), Ui.lp(w, -2).apply { topMargin = dp(3) })
        Ui.press(b, null, dp(10).toFloat())
        b.setOnClickListener { onClick() }
        b.setOnLongClickListener { songMenu(v, null); true }
        return b.also { it.layoutParams = Ui.lp(w, -2).apply { marginEnd = dp(12) } }
    }

    private fun plistShelf(lists: List<Plist>): View {
        val row = Ui.lin(this, false).apply { setPadding(dp(16), 0, dp(8), 0) }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val w = dp(136)
        lists.forEach { p ->
            val b = Ui.lin(this)
            b.addView(plistArt(p, w, dp(10).toFloat()), Ui.lp(w, w))
            b.addView(Ui.tv(this, p.name, 13.5f, Ui.fg, Ui.semi(this), 1), Ui.lp(w, -2).apply { topMargin = dp(8) })
            b.addView(Ui.tv(this, "${p.songs.size}곡", 12f, Ui.fg2, null, 1), Ui.lp(w, -2).apply { topMargin = dp(3) })
            Ui.press(b, null, dp(10).toFloat())
            b.setOnClickListener { openDetail(K_PL + p.id) }
            row.addView(b, Ui.lp(w, -2).apply { marginEnd = dp(12) })
        }
        // 새로 만들기 카드
        val add = Ui.lin(this)
        val box = Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(Ui.soft, dp(10).toFloat()) }
        box.addView(Ui.emo(this, "➕", 30f))
        add.addView(box, Ui.lp(w, w))
        add.addView(Ui.tv(this, "새 플레이리스트", 13.5f, Ui.fg2, Ui.semi(this), 1), Ui.lp(w, -2).apply { topMargin = dp(8) })
        Ui.press(add, null, dp(10).toFloat())
        add.setOnClickListener { newPlist(null) }
        row.addView(add, Ui.lp(w, -2))
        return hs
    }

    /** 플레이리스트 그림: 첫 곡 앨범아트 (빈 목록은 🎵) */
    private fun plistArt(p: Plist, size: Int, r: Float): View {
        val first = p.songs.firstOrNull()
        if (first == null) {
            val box = Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(Ui.soft, r) }
            box.addView(Ui.emo(this, "🎵", if (size >= dp(100)) 40f else 22f))
            return box
        }
        val iv = artView(r)
        Img.load(iv, Yt.art(first), 360)
        return iv
    }

    private fun artView(r: Float): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clip(this, r)
    }

    // ── 곡 한 줄 ──
    /** @param from 이 목록에서 빼기 메뉴용 (K_LIKED·K_RECENT·K_PL+ID, 없으면 null) */
    /** @param change 순위 옆 작은 글 (▲3·▼2·NEW·–·5번) */
    private fun songRow(v: Vid, rank: Int = 0, from: String?, change: String? = null, note: String? = null, onClick: () -> Unit): View {
        val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(7), dp(4), dp(7)) }
        if (rank > 0) {
            val rc = Ui.lin(this, true, Gravity.CENTER_HORIZONTAL)
            rc.addView(Ui.tv(this, rank.toString(), 15f, if (rank <= 3) ACC else Ui.fg2, Ui.title(this)).apply { gravity = Gravity.CENTER })
            if (change != null) {
                val col = when {
                    change.startsWith("▲") -> 0xFFF04452.toInt()
                    change.startsWith("▼") -> 0xFF3182F6.toInt()
                    change == "NEW" -> ACC
                    else -> Ui.fg3
                }
                rc.addView(Ui.tv(this, change, 10f, col, Ui.semi(this)).apply { gravity = Gravity.CENTER }, Ui.lp(-2, -2).apply { topMargin = dp(1) })
            }
            r.addView(rc, Ui.lp(dp(30), -2).apply { marginEnd = dp(6) })
        }
        val iv = artView(dp(6).toFloat())
        r.addView(iv, Ui.lp(dp(50), dp(50)))
        Img.load(iv, Yt.art(v), 160)
        val tx = Ui.lin(this).apply { setPadding(dp(12), 0, dp(4), 0) }
        val now = Mq.current()?.id == v.id
        tx.addView(Ui.tv(this, (if (now) "♪ " else "") + v.title, 15f, if (now) ACC else Ui.fg, Ui.semi(this), 1))
        val sub = listOf(v.channel, Fmt.dur(v.duration)).filter { it.isNotEmpty() }.joinToString(" · ")
        tx.addView(Ui.tv(this, sub, 12.5f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(4) })
        if (!note.isNullOrEmpty()) tx.addView(Ui.tv(this, note, 11f, Ui.fg3, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
        r.addView(tx, Ui.lp(0, -2, 1f))
        r.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg2, 40, 10, "더 보기") { songMenu(v, from) })
        Ui.press(r, null, 0f)
        r.setOnClickListener { onClick() }
        r.setOnLongClickListener { songMenu(v, from); true }
        return r
    }

    // ── 검색 ──
    private fun renderRecentSearches() {
        searchList.removeAllViews()
        val l = Prefs.searches()
        if (l.isEmpty()) {
            searchList.addView(state("🔍", "노래·가수·앨범을 찾아보세요", "유튜브 뮤직의 노래를 소리만 들어요"))
            return
        }
        searchList.addView(Ui.tv(this, "최근 검색어", 14f, Ui.fg2, Ui.semi(this)).apply { setPadding(dp(20), dp(12), dp(20), dp(6)) })
        l.take(20).forEach { q ->
            val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), 0, dp(6), 0) }
            r.addView(Ui.emo(this, "🕘", 15f), Ui.lp(-2, -2).apply { marginEnd = dp(12) })
            r.addView(Ui.tv(this, q, 15f, Ui.fg, null, 1), Ui.lp(0, -2, 1f))
            r.addView(Ui.icon(this, R.drawable.ic_close, Ui.fg3, 40, 12, "지우기") {
                Prefs.removeSearch(q)
                renderRecentSearches()
            })
            Ui.press(r, null, 0f)
            r.setOnClickListener {
                searchBox.setText(q)
                searchBox.setSelection(q.length)
                search(q)
            }
            searchList.addView(r, Ui.lp(-1, dp(48)))
        }
    }

    private fun search(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        hideKeyboard()
        // 링크를 붙여 넣으면 그 노래를 바로
        if (q.startsWith("http")) {
            Yt.idOf(q)?.let { id ->
                handleIntent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=$id"))
                return
            }
        }
        Prefs.addSearch(q)
        searchedFor = q
        searchList.removeAllViews()
        searchList.addView(Ui.tv(this, "찾는 중…", 14f, Ui.fg3).apply { setPadding(dp(20), dp(18), dp(20), dp(18)) })
        val kids = Prefs.mKids
        Yt.io.execute {
            // 키즈 모드: '동요'를 붙여 찾고, 모음·긴 영상은 뺌
            val l = try { if (kids) KidsRec.pick(Yt.musicSongs(KidsRec.query(q))) else Yt.music(q) } catch (_: Throwable) { null }
            main.post {
                if (isDestroyed || searchedFor != q) return@post
                searchList.removeAllViews()
                if (l == null) {
                    searchList.addView(state("📡", "검색하지 못했어요", "인터넷 연결을 확인하고 다시 찾아 주세요"))
                    return@post
                }
                if (l.isEmpty()) {
                    searchList.addView(state("🤔", if (kids) "찾는 동요가 없어요" else "찾는 노래가 없어요", "다른 낱말로 찾아 주세요"))
                    return@post
                }
                searchList.addView(Ui.tv(this, if (kids) "동요" else "노래", 15f, Ui.fg, Ui.title(this)).apply { setPadding(dp(20), dp(10), dp(20), dp(6)) })
                // 검색한 노래를 누르면 그 곡부터, 끝나면 비슷한 곡으로 이어 듣기 (유튜브 뮤직처럼)
                Fill.list(searchList, l, 10, 10) { v -> songRow(v, from = null) { Mq.start(listOf(v), 0); showNp(true) } }
                searchScroll.scrollTo(0, 0)
            }
        }
    }

    // ── 보관함 ──
    private fun renderLib() {
        libBox.removeAllViews()
        val liked = myLiked()
        val hist = myHist()
        fun big(emoji: String, title: String, sub: String, key: String) {
            val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
            val box = Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(Ui.soft, dp(10).toFloat()) }
            box.addView(Ui.emo(this, emoji, 26f))
            r.addView(box, Ui.lp(dp(56), dp(56)))
            val tx = Ui.lin(this).apply { setPadding(dp(14), 0, 0, 0) }
            tx.addView(Ui.tv(this, title, 16f, Ui.fg, Ui.semi(this), 1))
            tx.addView(Ui.tv(this, sub, 13f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(4) })
            r.addView(tx, Ui.lp(0, -2, 1f))
            Ui.press(r, null, 0f)
            r.setOnClickListener {
                when (key) {
                    "chart" -> openChart(chartKind)
                    "stats" -> openStats()
                    else -> openDetail(key)
                }
            }
            libBox.addView(r)
        }
        libBox.addView(Ui.tv(this, "보관함", 22f, Ui.fg, Ui.title(this)).apply { setPadding(dp(18), dp(14), dp(18), dp(8)) })
        val kids = Prefs.mKids
        big("❤️", if (kids) "좋아하는 동요" else "좋아요 표시한 곡", "${liked.size}곡", K_LIKED)
        big("🕘", if (kids) "최근 들은 동요" else "최근 들은 곡", "${hist.size}곡", K_RECENT)
        big("🏆", if (kids) "동요 차트 TOP100" else "인기 차트 TOP100", if (kids) "멜론 · 지니 동요" else "멜론 · 유튜브 뮤직", "chart")
        big("📊", "내 음악 결산", "많이 들은 곡 · 1년 전 오늘", "stats")
        libBox.addView(section("📂", "내 플레이리스트", "새로 만들기") { newPlist(null) })
        val lists = myLists()
        if (lists.isEmpty()) {
            libBox.addView(Ui.tv(this, "아직 플레이리스트가 없어요\n노래의 ⋮ → '플레이리스트에 담기'로 만들 수 있어요", 13.5f, Ui.fg3).apply {
                setPadding(dp(20), dp(6), dp(20), dp(12))
                setLineSpacing(0f, 1.3f)
            })
        }
        lists.forEach { p ->
            val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(8), dp(4), dp(8)) }
            r.addView(plistArt(p, dp(56), dp(8).toFloat()), Ui.lp(dp(56), dp(56)))
            val tx = Ui.lin(this).apply { setPadding(dp(14), 0, 0, 0) }
            tx.addView(Ui.tv(this, p.name, 16f, Ui.fg, Ui.semi(this), 1))
            tx.addView(Ui.tv(this, "플레이리스트 · ${p.songs.size}곡", 13f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(4) })
            r.addView(tx, Ui.lp(0, -2, 1f))
            r.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg2, 40, 10, "더 보기") { plistMenu(p) })
            Ui.press(r, null, 0f)
            r.setOnClickListener { openDetail(K_PL + p.id) }
            libBox.addView(r)
        }
    }

    // ── 목록 보기 (좋아요·최근·플레이리스트) ──
    private fun detailSongs(key: String): Pair<String, List<Vid>>? = when {
        key == K_LIKED -> (if (Prefs.mKids) "좋아하는 동요" else "좋아요 표시한 곡") to myLiked()
        key == K_RECENT -> (if (Prefs.mKids) "최근 들은 동요" else "최근 들은 곡") to myHist()
        key == K_ONAIR -> "라디오·찾은 곡" to RadioSong.vids()
        key.startsWith(K_PL) -> Prefs.plist(key.removePrefix(K_PL))?.let { it.name to it.songs }
        else -> null
    }

    /** 위에 덮는 목록 화면 하나 (뒤로 단추 포함) — (화면, 내용 칸) */
    private fun pushPage(key: String, anim: Boolean = true, more: (() -> Unit)? = null): Pair<ScrollView, LinearLayout> {
        closeDetail()
        detailKey = key
        val box = Ui.lin(this).apply { setPadding(0, 0, 0, dp(24)) }
        val sc = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Ui.bg)
            addView(box, ViewGroup.LayoutParams(-1, -2))
        }
        val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(4), dp(4), dp(8), 0) }
        head.addView(Ui.icon(this, R.drawable.ic_back, Ui.fg, desc = "뒤로") { closeDetail() })
        head.addView(View(this), Ui.lp(0, 1, 1f))
        if (more != null) head.addView(Ui.icon(this, R.drawable.ic_more, Ui.fg, desc = "메뉴") { more() })
        box.addView(head)
        detail = sc
        content.addView(sc, Ui.flp(-1, -1))
        if (anim) {
            sc.alpha = 0f
            sc.translationX = dp(24).toFloat()
            sc.animate().alpha(1f).translationX(0f).setDuration(160).start()
        }
        return sc to box
    }

    private fun openDetail(key: String, anim: Boolean = true) {
        val (name, songs) = detailSongs(key) ?: return
        val pl = if (key.startsWith(K_PL)) Prefs.plist(key.removePrefix(K_PL)) else null
        val more: (() -> Unit)? = when {
            pl != null -> { { plistMenu(pl) } }
            key == K_ONAIR && songs.isNotEmpty() -> { { onairMenu() } }
            else -> null
        }
        val (_, box) = pushPage(key, anim, more)
        // 머리: 그림 · 이름 · 곡 수 · ▶ 재생 · 🔀 셔플
        val top = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(4), dp(20), dp(12)) }
        val artSize = dp(112)
        val art: View = when {
            key == K_LIKED -> Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(0xFFFFE3E8.toInt(), dp(12).toFloat()); addView(Ui.emo(this@MusicActivity, "❤️", 44f)) }
            key == K_RECENT -> Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(Ui.soft, dp(12).toFloat()); addView(Ui.emo(this@MusicActivity, "🕘", 44f)) }
            key == K_ONAIR -> Ui.lin(this, true, Gravity.CENTER).apply { background = Ui.rect(0xFFE5DBFF.toInt(), dp(12).toFloat()); addView(Ui.emo(this@MusicActivity, "📻", 44f)) }
            else -> plistArt(Plist("", name, songs), artSize, dp(12).toFloat())
        }
        top.addView(art, Ui.lp(artSize, artSize))
        val tx = Ui.lin(this).apply { setPadding(dp(16), 0, 0, 0) }
        tx.addView(Ui.tv(this, name, 21f, Ui.fg, if (key.startsWith(K_PL)) Ui.semi(this) else Ui.title(this), 2))
        val mins = songs.sumOf { maxOf(0L, it.duration) } / 60
        tx.addView(Ui.tv(this, "${songs.size}곡" + (if (mins > 0) " · 약 ${mins}분" else ""), 13.5f, Ui.fg2), Ui.lp(-1, -2).apply { topMargin = dp(6) })
        top.addView(tx, Ui.lp(0, -2, 1f))
        box.addView(top)
        if (songs.isNotEmpty()) {
            val btns = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), 0, dp(16), dp(8)) }
            btns.addView(bigBtn("▶", "재생", true) { Mq.start(songs, 0, false, src = key); showNp(true) }, Ui.lp(0, dp(46), 1f).apply { marginEnd = dp(8) })
            btns.addView(bigBtn("🔀", "셔플", false) { Mq.start(songs, -1, true, src = key); showNp(true) }, Ui.lp(0, dp(46), 1f))
            box.addView(btns)
        } else if (key == K_ONAIR) {
            box.addView(state("📻", "아직 찾은 곡이 없어요", "MBC·SBS에서 나온 곡과 '곡 찾기'·'이 음악 뭐지?'로 찾은 곡이 여기에 모여요"))
        } else {
            box.addView(state("🎵", "아직 담긴 노래가 없어요", "노래의 ⋮ → '플레이리스트에 담기'"))
        }
        val list = Ui.lin(this)
        box.addView(list)
        // 라디오에서 나온 곡: 어느 방송·몇 시에 나왔는지
        val notes = if (key == K_ONAIR) onairNotes() else emptyMap()
        // 같은 목록을 셔플로 듣는 중이면 섞인 순서는 그대로 두고 그 곡만 바로
        Fill.list(list, songs, 14, 14) { v -> songRow(v, from = key, note = notes[v.id]) { Mq.tapIn(songs, songs.indexOfFirst { it.id == v.id }, key); showNp(true) } }
    }

    private fun bigBtn(sym: String, label: String, primary: Boolean, onClick: () -> Unit): View {
        val b = Ui.lin(this, false, Gravity.CENTER)
        val fg = if (primary) Color.WHITE else Ui.fg
        if (sym == "▶") b.addView(ImageView(this).apply { setImageResource(R.drawable.ic_play); imageTintList = ColorStateList.valueOf(fg) }, Ui.lp(dp(20), dp(20)).apply { marginEnd = dp(6) })
        else b.addView(Ui.emo(this, sym, 15f), Ui.lp(-2, -2).apply { marginEnd = dp(6) })
        b.addView(Ui.tv(this, label, 15f, fg, Ui.semi(this)))
        Ui.press(b, Ui.rect(if (primary) ACC else Ui.soft, dp(23).toFloat()), dp(23).toFloat())
        b.setOnClickListener { onClick() }
        return b
    }

    private fun closeDetail() {
        detail?.let { content.removeView(it) }
        detail = null
        detailKey = null
    }

    /** 좋아요·플레이리스트가 바뀌면 보고 있는 목록을 다시 */
    private fun refreshDetail() {
        val k = detailKey ?: return
        // 차트·결산 화면은 그대로
        if (!(k == K_LIKED || k == K_RECENT || k == K_ONAIR || k.startsWith(K_PL))) return
        val y = detail?.scrollY ?: 0
        if (detailSongs(k) == null) {
            closeDetail()
            return
        }
        openDetail(k, anim = false)
        detail?.post { detail?.scrollTo(0, y) }
    }

    // ── 메뉴 ──
    private fun songMenu(v: Vid, from: String?) {
        if (Radio.isRadio(v)) {
            radioMenu(v)
            return
        }
        Sheet.open(this, null) { c, d ->
            // 곡 머리
            val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(4), dp(20), dp(10)) }
            val iv = artView(dp(6).toFloat())
            Img.load(iv, Yt.art(v), 160)
            head.addView(iv, Ui.lp(dp(46), dp(46)))
            val tx = Ui.lin(this).apply { setPadding(dp(12), 0, 0, 0) }
            tx.addView(Ui.tv(this, v.title, 15f, Ui.fg, Ui.semi(this), 2))
            tx.addView(Ui.tv(this, v.channel, 13f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
            head.addView(tx, Ui.lp(0, -2, 1f))
            c.addView(head)
            c.addView(View(this).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
            Sheet.row(this, c, "⏭️", "다음에 재생", "") {
                d.dismiss()
                Mq.playNext(v)
                snack("다음에 재생할게요", "⏭️")
            }
            Sheet.row(this, c, "➕", "재생목록 끝에 추가", "") {
                d.dismiss()
                Mq.add(v)
                snack("재생목록 끝에 넣었어요", "➕")
            }
            Sheet.row(this, c, "🎛️", "이 곡으로 믹스", "비슷한 곡을 이어서") {
                d.dismiss()
                Mq.mix(v)
                showNp(true)
            }
            val liked = Prefs.isLiked(v.id)
            Sheet.row(this, c, if (liked) "💔" else "❤️", if (liked) "좋아요 취소" else "좋아요", if (liked) "" else "비슷한 곡을 더 추천") {
                d.dismiss()
                real(v) { toggleLike(it) }
            }
            if (!liked) Sheet.row(this, c, "👎", "싫어요", "이 곡은 다시 안 나오고 비슷한 추천도 줄여요") {
                d.dismiss()
                real(v) { dislike(it) }
            }
            Sheet.row(this, c, "📂", "플레이리스트에 담기", "") {
                d.dismiss()
                real(v) { pickPlist(it) }
            }
            Sheet.row(this, c, "📺", "영상으로 보기", "깃털 튜브") {
                d.dismiss()
                real(v) { watchVideo(it) }
            }
            if (from == K_NOW) {
                Sheet.row(this, c, "🌙", "잠자기 타이머", sleepLabel()) {
                    d.dismiss()
                    sleepMenu()
                }
            }
            when {
                from == K_RECENT -> Sheet.row(this, c, "🗑️", "최근 들은 곡에서 빼기", "") {
                    d.dismiss()
                    Prefs.removeHistory(v.id)
                    homeKey = ""
                    refreshDetail()
                }
                from != null && from.startsWith(K_PL) -> Sheet.row(this, c, "🗑️", "이 플레이리스트에서 빼기", "") {
                    d.dismiss()
                    Prefs.removeFromPlist(from.removePrefix(K_PL), v.id)
                }
            }
            Sheet.row(this, c, "🔗", "공유", "") {
                d.dismiss()
                real(v) { share(it) }
            }
        }
    }

    /** 차트·AI 추천 곡이면 유튜브 뮤직에서 찾은 뒤에 (찾은 곡으로) */
    private fun real(v: Vid, then: (Vid) -> Unit) {
        if (!Resolve.pending(v)) {
            then(v)
            return
        }
        Resolve.known(v)?.let {
            then(it)
            return
        }
        snack("유튜브에서 이 곡을 찾는 중…", "🔍")
        Yt.io.execute {
            val r = Resolve.find(v)
            main.post {
                if (isDestroyed) return@post
                if (r == null) snack("유튜브에서 이 곡을 찾지 못했어요", "🤔") else then(r)
            }
        }
    }

    /** 깃털 튜브에서 지금 자리부터 영상으로 (소리는 멈춤) */
    private fun watchVideo(v: Vid) {
        val pl = Hub.peek()
        val sec = if (Mq.current()?.id == v.id && pl != null && pl.mediaItemCount > 0) pl.currentPosition / 1000 else 0L
        val url = "https://www.youtube.com/watch?v=${v.id}" + (if (sec > 0) "&t=${sec}s" else "")
        val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage("com.featherx.tube")
        try {
            startActivity(i)
            if (Mq.current()?.id == v.id) pl?.pause()
        } catch (_: Exception) {
            snack("깃털 튜브가 없어서 열지 못했어요", "📺")
        }
    }

    private fun sleepLabel(): String = when {
        Hub.sleepAtEnd -> "이 곡 끝나면"
        Hub.sleepAt > 0 -> "${maxOf(1L, (Hub.sleepAt - System.currentTimeMillis() + 59_999) / 60_000)}분 남음"
        else -> "꺼짐"
    }

    /** 잠자기 타이머 (깃털 튜브와 같은 타이머) */
    /** 라디오 방송 메뉴 (지금 재생 화면 ⋮) */
    private fun radioMenu(v: Vid) {
        Sheet.open(this, null) { c, d ->
            val head = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(20), dp(4), dp(20), dp(10)) }
            val iv = artView(dp(6).toFloat())
            Img.load(iv, Yt.art(v), 160)
            head.addView(iv, Ui.lp(dp(46), dp(46)))
            val tx = Ui.lin(this).apply { setPadding(dp(12), 0, 0, 0) }
            tx.addView(Ui.tv(this, v.title, 15f, Ui.fg, Ui.semi(this), 2))
            tx.addView(Ui.tv(this, "실시간 · ${v.channel}", 13f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
            head.addView(tx, Ui.lp(0, -2, 1f))
            c.addView(head)
            c.addView(View(this).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
            val fav = Radio.isFav(v.id)
            Sheet.row(this, c, "⭐", if (fav) "즐겨찾기에서 빼기" else "즐겨찾기에 넣기", if (fav) "" else "라디오 탭 맨 위에") {
                d.dismiss()
                toggleRadioFav(v, RADIO_FAV)
            }
            Sheet.row(this, c, "📻", "방송 목록", "다른 방송 고르기") {
                d.dismiss()
                hideNp()
                selectTab(Tab.RADIO)
            }
            Sheet.row(this, c, "🔄", "지금 방송으로", "멈췄던 곳이 아니라 실시간 위치부터") {
                d.dismiss()
                val pl = Hub.peek()
                if (pl == null || pl.mediaItemCount == 0) {
                    Mq.play()
                } else {
                    pl.seekToDefaultPosition()
                    if (pl.playbackState == Player.STATE_IDLE) pl.prepare()
                    pl.play()
                }
            }
            Sheet.row(this, c, "🌙", "잠자기 타이머", sleepLabel()) {
                d.dismiss()
                sleepMenu()
            }
        }
    }

    private fun sleepMenu() {
        Sheet.open(this, "🌙 잠자기 타이머 · ${sleepLabel()}") { c, d ->
            listOf(15, 30, 45, 60, 90).forEach { m ->
                Sheet.row(this, c, "⏱️", "${m}분 뒤", "") {
                    d.dismiss()
                    Hub.setSleep(m)
                    snack("${m}분 뒤에 멈출게요", "🌙")
                }
            }
            // 라디오는 끝이 없어서 '이 곡 끝나면'이 없음
            if (!Radio.isRadio(Mq.current())) Sheet.row(this, c, "🎵", "이 곡 끝나면", "") {
                d.dismiss()
                Hub.setSleep(-1)
                snack("이 곡이 끝나면 멈출게요", "🌙")
            }
            if (Hub.sleepAt > 0 || Hub.sleepAtEnd) {
                Sheet.row(this, c, "✖️", "타이머 끄기", "") {
                    d.dismiss()
                    Hub.setSleep(0)
                    snack("잠자기 타이머를 껐어요", "🌙")
                }
            }
        }
    }

    private fun share(v: Vid) {
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${v.title} - ${v.channel}\nhttps://music.youtube.com/watch?v=${v.id}"), "공유"))
        } catch (_: Exception) {
        }
    }

    private fun toggleLike(v: Vid) {
        val on = Prefs.toggleLike(v)
        // 좋아요: 듣는 중인 곡이면 비슷한 곡 세 곡을 바로 뒤에 (오토 재생 화면 ♡와 같음)
        val now = on && Mq.current()?.id == v.id
        if (on) {
            Taste.liked(v)
            Mq.curate(v)
        }
        snack(
            when {
                now -> "좋아요 — 비슷한 곡을 바로 뒤에 이어 드릴게요"
                on -> "좋아요 표시한 곡에 담았어요 · 빠른 선곡에 비슷한 곡이 더 나와요"
                else -> "좋아요를 취소했어요"
            },
            if (on) "❤️" else "💔",
        )
        updateLike()
    }

    /** 싫어요: 이 곡은 다시 안 나오고, 그 가수는 추천에서 뺌 (좋아요한 곡이 있는 가수는 곡만) */
    private fun dislike(v: Vid) {
        val artistLiked = Prefs.liked().any { it.channel == v.channel }
        Mq.dislike(v)
        homeKey = ""
        snack(if (artistLiked) "싫어요 — 이 곡은 다시 안 들려 드릴게요" else "싫어요 — 이 곡과 ${v.channel.substringBefore(" (").take(14)} 곡은 추천에서 뺄게요", "👎")
    }

    /** 설정 '싫어요 목록': 누르면 되돌림 */
    private fun dislikeMenu() {
        val songs = Taste.dislikedSongs()
        val artists = Taste.blockedArtists()
        Sheet.open(this, "👎 싫어요 목록 · 누르면 되돌려요") { c, d ->
            if (songs.isEmpty() && artists.isEmpty()) {
                c.addView(Ui.tv(this, "싫어요 한 곡이 없어요\n곡 메뉴나 오토 재생 화면의 👎로 표시해요", 14f, Ui.fg2).apply { setPadding(dp(20), dp(8), dp(20), dp(16)); setLineSpacing(0f, 1.3f) })
                return@open
            }
            artists.take(40).forEach { a ->
                Sheet.row(this, c, "🎤", a, "추천에서 뺀 가수 · 되돌리기") {
                    d.dismiss()
                    Taste.undoArtist(a)
                    homeKey = ""
                    snack("$a 곡을 다시 추천해요", "🎤")
                }
            }
            songs.take(60).forEach { v ->
                Sheet.row(this, c, "🎵", v.title, "${v.channel.take(16)} · 되돌리기") {
                    d.dismiss()
                    Taste.undoSong(v.id)
                    homeKey = ""
                    snack("'${v.title.take(16)}'을 다시 들려 드려요", "🎵")
                }
            }
        }
    }

    /** 담을 플레이리스트 고르기 (없으면 새로 만들기) */
    private fun pickPlist(v: Vid) {
        val lists = Prefs.plists()
        if (lists.isEmpty()) {
            newPlist(v)
            return
        }
        Sheet.open(this, "플레이리스트에 담기") { c, d ->
            Sheet.row(this, c, "➕", "새 플레이리스트", "") {
                d.dismiss()
                newPlist(v)
            }
            lists.forEach { p ->
                val has = p.songs.any { it.id == v.id }
                Sheet.row(this, c, "📂", p.name, if (has) "담겨 있음" else "${p.songs.size}곡") {
                    d.dismiss()
                    if (Prefs.addToPlist(p.id, v)) snack("'${p.name}'에 담았어요", "📂") else snack("이미 담겨 있어요", "📂")
                }
            }
        }
    }

    private fun askName(title: String, initial: String, ok: String, done: (String) -> Unit) {
        val e = EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            setSingleLine(true)
            hint = "플레이리스트 이름"
            typeface = Ui.reg(this@MusicActivity)
        }
        val wrap = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        val d = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton(ok) { _, _ -> done(e.text.toString()) }
            .setNegativeButton("취소", null)
            .create()
        d.setOnShowListener {
            e.requestFocus()
            main.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(e, 0) }, 100)
        }
        d.show()
    }

    private fun newPlist(first: Vid?) {
        askName("새 플레이리스트", "", "만들기") { name ->
            val p = Prefs.newPlist(name, first)
            snack(if (first != null) "'${p.name}'을 만들고 담았어요" else "'${p.name}'을 만들었어요", "📂")
        }
    }

    private fun plistMenu(p: Plist) {
        Sheet.open(this, p.name) { c, d ->
            if (p.songs.isNotEmpty()) {
                Sheet.row(this, c, "▶️", "재생", "") { d.dismiss(); Mq.start(p.songs, 0, false); showNp(true) }
                Sheet.row(this, c, "🔀", "셔플 재생", "") { d.dismiss(); Mq.start(p.songs, -1, true); showNp(true) }
                Sheet.row(this, c, "⏭️", "다음에 재생", "") {
                    d.dismiss()
                    p.songs.asReversed().forEach { Mq.playNext(it) }
                    snack("다음에 재생할게요", "⏭️")
                }
            }
            Sheet.row(this, c, "✏️", "이름 바꾸기", "") {
                d.dismiss()
                askName("이름 바꾸기", p.name, "바꾸기") { Prefs.renamePlist(p.id, it) }
            }
            Sheet.row(this, c, "🗑️", "플레이리스트 지우기", "") {
                d.dismiss()
                AlertDialog.Builder(this)
                    .setMessage("'${p.name}'을 지울까요? 담긴 노래 목록도 함께 지워져요.")
                    .setPositiveButton("지우기") { _, _ ->
                        Prefs.deletePlist(p.id)
                        snack("지웠어요", "🗑️")
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
    }

    /** 라디오에서 나온 곡: 곡 → '방송 · 시각 · 프로그램' */
    private fun onairNotes(): Map<String, String> {
        val heard = RadioSong.history().distinctBy { it.key() }
        return RadioSong.vids(heard).zip(heard).associate { (v, s) -> v.id to listOfNotNull(RadioSong.where(s), s.prog).joinToString(" · ") }
    }

    private fun onairMenu() {
        val songs = RadioSong.vids()
        Sheet.open(this, "라디오·찾은 곡") { c, d ->
            Sheet.row(this, c, "📂", "플레이리스트로 만들기", "${songs.size}곡을 새 플레이리스트에") {
                d.dismiss()
                askName("새 플레이리스트", "찾은 곡", "만들기") { name ->
                    Prefs.newPlistOf(name, songs)
                    snack("'$name'에 ${songs.size}곡을 담았어요", "📂")
                }
            }
            Sheet.row(this, c, "🗑️", "목록 비우기", "") {
                d.dismiss()
                AlertDialog.Builder(this)
                    .setMessage("라디오·찾은 곡 목록을 비울까요?")
                    .setPositiveButton("비우기") { _, _ ->
                        RadioSong.clearHistory()
                        snack("비웠어요", "🗑️")
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
    }

    private fun openSettings() {
        fun onOff(b: Boolean) = if (b) "켬" else "끔"
        Sheet.open(this, "설정") { c, d ->
            Sheet.row(this, c, "🧸", "키즈 모드 (동요만)", onOff(Prefs.mKids)) {
                d.dismiss()
                setKids(!Prefs.mKids)
            }
            Sheet.row(this, c, "🔁", "이어 듣기 (비슷한 곡 자동 재생)", onOff(Prefs.mRadio)) {
                d.dismiss()
                Prefs.mRadio = !Prefs.mRadio
                Mq.radioChanged()
                snack(if (Prefs.mRadio) "목록이 끝나면 비슷한 곡을 이어서 들려 드려요" else "목록이 끝나면 멈춰요", "🔁")
            }
            Sheet.row(this, c, "👎", "싫어요 목록", "${Taste.dislikedSongs().size}곡 · 가수 ${Taste.blockedArtists().size}") {
                d.dismiss()
                dislikeMenu()
            }
            Sheet.row(this, c, "🔀", "덜 반복되는 셔플", onOff(Prefs.mFresh)) {
                d.dismiss()
                Prefs.mFresh = !Prefs.mFresh
                snack(if (Prefs.mFresh) "셔플 때 최근 들은 곡은 뒤로, 같은 가수는 떨어뜨려요" else "셔플을 완전히 무작위로 섞어요", "🔀")
            }
            val offtopic = Prefs.sb && "music_offtopic" in Prefs.sbCats
            Sheet.row(this, c, "🎬", "음악 아닌 부분 건너뛰기", onOff(offtopic)) {
                d.dismiss()
                val cats = Prefs.sbCats.toMutableSet()
                if (offtopic) cats.remove("music_offtopic") else cats.add("music_offtopic")
                Prefs.sbCats = cats
                if (!offtopic) Prefs.sb = true
                snack(if (!offtopic) "뮤직비디오 속 드라마·대사 부분을 건너뛰어요" else "뮤직비디오를 처음부터 끝까지 들려 드려요", "🎬")
            }
            Sheet.row(this, c, "🎼", "음질", AUDIO_Q[Prefs.mAudioQ]) {
                d.dismiss()
                qualityMenu()
            }
            Sheet.row(this, c, "🔄", "차트 새로 받기", CHART_REFRESH[Prefs.mChartRefresh].substringBefore(" (")) {
                d.dismiss()
                chartRefreshMenu()
            }
            Sheet.row(this, c, "🔊", "소리 고르게 (곡마다 음량 맞춤)", if (AudioFx.supported) onOff(Prefs.stableVol) else "이 폰은 안 됨") {
                d.dismiss()
                if (!AudioFx.supported) return@row
                Prefs.stableVol = !Prefs.stableVol
                AudioFx.apply()
                snack(if (Prefs.stableVol) "작은 소리는 키우고 큰 소리는 눌러 고르게 들려요" else "원래 음량으로 들려요", "🔊")
            }
            Sheet.row(this, c, "🎚️", "이퀄라이저", if (AudioFx.supported) AudioFx.EQ_NAMES[Prefs.eq] ?: "기본" else "이 폰은 안 됨") {
                d.dismiss()
                if (AudioFx.supported) eqMenu()
            }
            Sheet.row(this, c, "🌊", "곡 사이 부드럽게", onOff(Prefs.mFade)) {
                d.dismiss()
                Prefs.mFade = !Prefs.mFade
                Hub.peek()?.let { if (!Prefs.mFade) it.volume = 1f }
                snack(if (Prefs.mFade) "곡 끝은 작아지고 다음 곡은 살며시 커져요" else "곡 사이를 그대로 이어요", "🌊")
            }
            Sheet.row(this, c, "📦", "들은 곡 임시 저장", onOff(Prefs.mCache) + (if (Prefs.mCache) " · ${MusicCache.used() shr 20}MB" else "")) {
                d.dismiss()
                cacheMenu()
            }
            Sheet.row(this, c, "🎧", "AI DJ · ChatGPT", if (Ai.signedIn()) Ai.email().ifEmpty { "연결됨" } else "연결 안 됨") {
                d.dismiss()
                if (!Ai.signedIn()) {
                    aiLogin()
                } else {
                    AlertDialog.Builder(this)
                        .setMessage("ChatGPT 연결을 끊을까요? AI DJ를 쓰려면 다시 로그인해야 해요.")
                        .setPositiveButton("끊기") { _, _ ->
                            Ai.logout()
                            renderHome(true)
                            snack("ChatGPT 연결을 끊었어요", "🎧")
                        }
                        .setNegativeButton("취소", null)
                        .show()
                }
            }
            Sheet.row(this, c, "🧹", "들은 기록 지우기", "최근 들은 곡 ${Prefs.history().size}곡 · 결산") {
                d.dismiss()
                AlertDialog.Builder(this)
                    .setMessage("최근 들은 곡과 결산(많이 들은 곡·1년 전 오늘) 기록을 모두 지울까요?")
                    .setPositiveButton("지우기") { _, _ ->
                        Prefs.clearList("history")
                        Plays.clear()
                        homeKey = ""
                        renderHome(true)
                        if (tab == Tab.LIB) renderLib()
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
            Sheet.row(this, c, "🔄", "업데이트", if (AppUpdate.ready() != null) "새 판 받아 둠" else BuildConfig.VERSION_NAME) {
                d.dismiss()
                AppUpdate.menu(this) { snack(it, "🔄") }
            }
            Sheet.row(this, c, "🧾", "진단 정보 복사", "노래가 멈추거나 문제가 있을 때 이 내용을 보내 주세요") {
                d.dismiss()
                val app = application as App
                val info = PlayLog.report(this, app.crashLog())
                getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("${Brand.name} 진단", info))
                app.clearCrash()
                snack("복사했어요 · 카톡 등에 붙여 넣어 보내 주세요", "📋")
            }
        }
    }

    /** 음질 (유튜브 무료 기준 — 256kbps는 유튜브 프리미엄 전용이라 없음) */
    private val AUDIO_Q = arrayOf("자동", "높음", "보통", "절약")

    private fun qualityMenu() {
        val about = arrayOf("와이파이 높음 · 데이터 보통", "Opus 160kbps", "AAC 128kbps", "약 50kbps")
        Sheet.open(this, "🎼 음질 · 4분 곡이 높음 5MB · 보통 4MB · 절약 1.5MB") { c, d ->
            AUDIO_Q.forEachIndexed { i, label ->
                Sheet.row(this, c, if (i == Prefs.mAudioQ) "✅" else "🎵", label, about[i]) {
                    d.dismiss()
                    Prefs.mAudioQ = i
                    snack("음질 $label · 다음 곡부터 바뀌어요", "🎼")
                }
            }
        }
    }

    /** 차트 새로 받기 (앱을 열어 차트를 볼 때만 — 뒤에서 몰래 받지 않음) */
    private val CHART_REFRESH = arrayOf("자동 (권장)", "1시간마다", "하루 한 번", "직접 누를 때만")

    private fun chartRefreshMenu() {
        val about = arrayOf("사이트 갱신에 맞춰", "1시간 지났으면", "날짜 바뀌면", "↻ 누를 때만")
        Sheet.open(this, "🔄 차트 새로 받기") { c, d ->
            CHART_REFRESH.forEachIndexed { i, label ->
                Sheet.row(this, c, if (i == Prefs.mChartRefresh) "✅" else "🔄", label, about[i]) {
                    d.dismiss()
                    Prefs.mChartRefresh = i
                    snack("차트 새로 받기: ${label.substringBefore(" (")}", "🔄")
                }
            }
            Sheet.row(this, c, "📶", "데이터에서는 3시간에 한 번", if (Prefs.mChartSaver) "켬" else "끔") {
                d.dismiss()
                Prefs.mChartSaver = !Prefs.mChartSaver
                snack(if (Prefs.mChartSaver) "모바일 데이터에서는 차트를 3시간에 한 번만 받아요" else "모바일 데이터에서도 와이파이처럼 받아요", "📶")
            }
            c.addView(
                Ui.tv(
                    this,
                    "앱을 열어 차트를 볼 때만 받아요 · 7개 차트 한 번에 약 2MB\n" +
                        "멜론·지니·FLO·벅스 매시 정각 · 스포티파이 하루 한 번(한국 시각 하루 반 늦게) · 애플 뮤직 매일 오후 4~5시 · 유튜브 뮤직 매주 월요일 새벽",
                    12f, Ui.fg3,
                ).apply { setPadding(dp(20), dp(10), dp(20), dp(4)); setLineSpacing(0f, 1.25f) },
            )
        }
    }

    private fun eqMenu() {
        Sheet.open(this, "🎚️ 이퀄라이저") { c, d ->
            AudioFx.EQ_NAMES.forEach { (k, label) ->
                Sheet.row(this, c, if (k == Prefs.eq) "✅" else "🎵", label, "") {
                    d.dismiss()
                    Prefs.eq = k
                    snack("이퀄라이저: $label", "🎚️")
                }
            }
        }
    }

    private fun cacheMenu() {
        Sheet.open(this, "📦 들은 곡 임시 저장") { c, d ->
            Sheet.row(this, c, if (Prefs.mCache) "✅" else "⬜", "다시 들을 때 데이터 아끼기", "최대 ${MusicCache.MAX shr 20}MB") {
                d.dismiss()
                Prefs.mCache = !Prefs.mCache
                snack(if (Prefs.mCache) "새로 받는 곡부터 폰에 잠깐 저장해요" else "새로 받는 곡부터 저장하지 않아요", "📦")
            }
            Sheet.row(this, c, "🧹", "저장한 곡 비우기", "${MusicCache.used() shr 20}MB") {
                d.dismiss()
                MusicCache.clear()
                snack("저장해 둔 곡을 비웠어요", "📦")
            }
        }
    }

    // ── 지금 재생 중 ──
    private fun buildNp() {
        // 아래로 끌어내리면 닫힘 (애플 뮤직·스포티파이처럼)
        np = DragDown(this).apply {
            visibility = View.GONE
            isClickable = true
            setBackgroundColor(0xFF121212.toInt())
        }
        val wrap = Ui.lin(this, !land)
        val c = Ui.lin(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        // 위: 닫기 · 제목 · 메뉴
        val top = Ui.lin(this, false, Gravity.CENTER_VERTICAL)
        top.addView(Ui.icon(this, R.drawable.ic_down, Color.WHITE, desc = "닫기") { hideNp() })
        top.addView(Ui.tv(this, "지금 재생 중", 13.5f, 0xCCFFFFFF.toInt(), Ui.semi(this)).apply { gravity = Gravity.CENTER }, Ui.lp(0, -2, 1f))
        top.addView(Ui.icon(this, R.drawable.ic_more, Color.WHITE, desc = "더 보기") { Mq.current()?.let { songMenu(it, K_NOW) } })
        // 앨범아트
        npArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; elevation = dp(8).toFloat() }
        Ui.clip(npArt, dp(12).toFloat(), 0xFF2A2A2A.toInt())
        // 남은 높이와 폭 중 작은 쪽에 맞춘 정사각 (작은 폰에서도 버튼이 잘리지 않게)
        val artBox = FrameLayout(this)
        npArtWrap = Square(this).apply { addView(npArt, Ui.flp(-1, -1)) }
        artGestures(npArtWrap)
        artBox.addView(npArtWrap, Ui.flp(-1, -1, Gravity.CENTER))
        artBox.addView(buildLyrics(), Ui.flp(-1, -1))
        // 제목·가수·좋아요·담기
        val info = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(18), 0, dp(6), 0) }
        val tx = Ui.lin(this)
        npTitle = Ui.tv(this, "", 21f, Color.WHITE, Ui.semi(this)).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
        }
        npSub = Ui.tv(this, "", 15f, 0xB3FFFFFF.toInt(), null, 1)
        npSong = Ui.tv(this, "", 14.5f, ACC_LIGHT, Ui.semi(this), 1).apply {
            visibility = View.GONE
            setOnClickListener {
                hideNp()
                openDetail(K_ONAIR)
            }
        }
        tx.addView(npTitle)
        tx.addView(npSub, Ui.lp(-1, -2).apply { topMargin = dp(6) })
        tx.addView(npSong, Ui.lp(-1, -2).apply { topMargin = dp(6) })
        info.addView(tx, Ui.lp(0, -2, 1f))
        npFind = Ui.tv(this, "곡 찾기", 13.5f, Color.WHITE, Ui.semi(this), 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            contentDescription = "지금 나오는 곡 찾기"
            visibility = View.GONE
            Ui.press(this, Ui.rect(ACC, dp(19).toFloat()), dp(19).toFloat())
            setOnClickListener { RadioTap.find(Mq.current()?.id) }
        }
        info.addView(npFind, Ui.lp(-2, dp(38)).apply { marginStart = dp(8); marginEnd = dp(12) })
        npLike = Ui.icon(this, R.drawable.ic_heart_o, Color.WHITE, 46, 10, "좋아요") { Mq.current()?.let { toggleLike(it) } }
        info.addView(npLike)
        npAdd = Ui.icon(this, R.drawable.ic_playlist_add, Color.WHITE, 46, 10, "플레이리스트에 담기") { Mq.current()?.let { pickPlist(it) } }
        info.addView(npAdd)
        // 이 분위기 그대로 (벅스 '함께 들으면 좋은 곡'·멜론 믹스업처럼 한 번에)
        npMix = Ui.icon(this, R.drawable.ic_mix, Color.WHITE, 46, 11, "이 곡으로 믹스") {
            Mq.current()?.let {
                Mq.mix(it)
                snack("'${it.title}'와 비슷한 곡으로 이어 들어요", "🎛️")
            }
        }
        info.addView(npMix)
        npLyric = Ui.tv(this, "", 15f, 0xCCFFFFFF.toInt(), Ui.semi(this), 2).apply {
            setPadding(dp(18), dp(2), dp(18), dp(2))
            setLineSpacing(0f, 1.2f)
            visibility = View.GONE
            setOnClickListener { toggleLyrics() }
        }
        npRoute = Ui.tv(this, "", 12f, 0x99FFFFFF.toInt(), null, 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { routeMenu() }
        }
        // 재생 위치
        npSeek = SeekBar(this).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) npPos.text = fmt(durMs() * p / 1000)
                }
                override fun onStartTrackingTouch(s: SeekBar) {
                    seeking = true
                }
                override fun onStopTrackingTouch(s: SeekBar) {
                    seeking = false
                    val pl = Hub.peek()
                    val ms = durMs() * s.progress / 1000
                    if (pl != null && pl.mediaItemCount > 0) pl.seekTo(ms) else Mq.current()?.let { Mq.playAt(Mq.pos, ms, false) }
                }
            })
        }
        val times = Ui.lin(this, false).apply { setPadding(dp(18), 0, dp(18), 0) }
        npPos = Ui.tv(this, "0:00", 12f, 0xB3FFFFFF.toInt())
        npDur = Ui.tv(this, "0:00", 12f, 0xB3FFFFFF.toInt())
        npAb = Ui.tv(this, "", 11.5f, ACC_LIGHT, Ui.semi(this), 1).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener {
                Mq.setAb(-1, -1)
                snack("구간 반복을 껐어요", "🔁")
            }
        }
        times.addView(npPos, Ui.lp(0, -2, 1f))
        times.addView(npAb, Ui.lp(-2, -2))
        times.addView(View(this), Ui.lp(0, 1, 1f))
        times.addView(npDur)
        // 버튼: 셔플 · 이전 · 재생 · 다음 · 반복
        val ctr = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(10), 0, dp(10), 0) }
        npShuffle = Ui.icon(this, R.drawable.ic_shuffle, Color.WHITE, 48, 12, "셔플") {
            Mq.setShuffle(!Mq.shuffle)
            snack(if (Mq.shuffle) "셔플을 켰어요" else "셔플을 껐어요", "🔀")
        }
        npRepeat = Ui.icon(this, R.drawable.ic_repeat, Color.WHITE, 48, 12, "반복") {
            Mq.cycleRepeat()
            snack(when (Mq.repeat) { 1 -> "전체 반복"; 2 -> "한 곡 반복"; else -> "반복 안 함" }, "🔁")
        }
        npPlay = ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            imageTintList = ColorStateList.valueOf(0xFF121212.toInt())
            val p = dp(18)
            setPadding(p, p, p, p)
            contentDescription = "재생"
            Ui.press(this, Ui.oval(Color.WHITE), dp(36).toFloat())
            setOnClickListener { Mq.toggle() }
        }
        ctr.addView(npShuffle)
        ctr.addView(View(this), Ui.lp(0, 1, 1f))
        ctr.addView(Ui.icon(this, R.drawable.ic_prev, Color.WHITE, 60, 12, "이전 곡") { Mq.prev() })
        ctr.addView(View(this), Ui.lp(0, 1, 1f))
        ctr.addView(npPlay, Ui.lp(dp(72), dp(72)))
        ctr.addView(View(this), Ui.lp(0, 1, 1f))
        ctr.addView(Ui.icon(this, R.drawable.ic_next, Color.WHITE, 60, 12, "다음 곡으로 넘기기") { Mq.next() })
        ctr.addView(View(this), Ui.lp(0, 1, 1f))
        ctr.addView(npRepeat)
        // 아래: 다음 곡 목록
        val queueBtn = Ui.lin(this, false, Gravity.CENTER)
        fun npBtn(icon: Int, label: String, pad: Int = 16, onClick: () -> Unit): Pair<View, TextView> {
            val b = Ui.lin(this, false, Gravity.CENTER).apply { setPadding(dp(pad), 0, dp(pad + 2), 0) }
            b.addView(ImageView(this).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(Color.WHITE) }, Ui.lp(dp(20), dp(20)).apply { marginEnd = dp(8) })
            val t = Ui.tv(this, label, 14f, Color.WHITE, Ui.semi(this))
            b.addView(t)
            Ui.press(b, Ui.rect(0x26FFFFFF, dp(20).toFloat()), dp(20).toFloat())
            b.setOnClickListener { onClick() }
            return b to t
        }
        val (lyrBtn, lyrT) = npBtn(R.drawable.ic_lyrics, "가사") { toggleLyrics() }
        lyrLabel = lyrT
        queueBtn.addView(lyrBtn, Ui.lp(-2, dp(40)).apply { marginEnd = dp(10) })
        queueBtn.addView(npBtn(R.drawable.ic_queue, "다음 곡") { openQueue() }.first, Ui.lp(-2, dp(40)))
        npSongBtns = queueBtn
        // 라디오: 가사·다음 곡 대신 방송 목록·잠자기
        val radioBtns = Ui.lin(this, false, Gravity.CENTER).apply { visibility = View.GONE }
        radioBtns.addView(npBtn(R.drawable.ic_radio, "방송 목록", 12) {
            hideNp()
            selectTab(Tab.RADIO)
        }.first, Ui.lp(-2, dp(40)).apply { marginEnd = dp(8) })
        // 라디오에서 나온 곡 (MBC·SBS를 들으면서 나온 곡 — 나중에 찾아 듣기)
        radioBtns.addView(npBtn(R.drawable.ic_music_note, "나온 곡", 12) {
            hideNp()
            openDetail(K_ONAIR)
        }.first, Ui.lp(-2, dp(40)).apply { marginEnd = dp(8) })
        val (sleepBtn, sleepT) = npBtn(R.drawable.ic_bedtime, "잠자기", 12) { sleepMenu() }
        npSleepT = sleepT
        radioBtns.addView(sleepBtn, Ui.lp(-2, dp(40)))
        npRadioBtns = radioBtns

        if (!land) {
            c.addView(top, Ui.lp(-1, dp(52)))
            c.addView(artBox, Ui.lp(-1, 0, 1f).apply { leftMargin = dp(22); rightMargin = dp(22); topMargin = dp(12); bottomMargin = dp(14) })
            c.addView(npLyric, Ui.lp(-1, -2).apply { bottomMargin = dp(8) })
            c.addView(info, Ui.lp(-1, -2))
            c.addView(npSeek, Ui.lp(-1, -2).apply { topMargin = dp(14); leftMargin = dp(2); rightMargin = dp(2) })
            c.addView(times, Ui.lp(-1, -2).apply { topMargin = dp(2) })
            c.addView(ctr, Ui.lp(-1, -2).apply { topMargin = dp(10) })
            c.addView(queueBtn, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(14) })
            c.addView(radioBtns, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(14) })
            c.addView(npRoute, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6); bottomMargin = dp(10) })
            wrap.addView(c, Ui.lp(-1, -1))
        } else {
            // 가로: 왼쪽 앨범아트, 오른쪽 조작
            val left = Ui.lin(this)
            left.addView(top, Ui.lp(-1, dp(52)))
            left.addView(artBox, Ui.lp(-1, 0, 1f).apply { leftMargin = dp(20); rightMargin = dp(12); bottomMargin = dp(16) })
            wrap.addView(left, Ui.lp(0, -1, 1f))
            c.addView(View(this), Ui.lp(-1, 0, 1f))
            c.addView(npLyric, Ui.lp(-1, -2).apply { bottomMargin = dp(6) })
            c.addView(info, Ui.lp(-1, -2))
            c.addView(npSeek, Ui.lp(-1, -2).apply { topMargin = dp(10) })
            c.addView(times, Ui.lp(-1, -2))
            c.addView(ctr, Ui.lp(-1, -2).apply { topMargin = dp(6) })
            c.addView(queueBtn, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10) })
            c.addView(radioBtns, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10) })
            c.addView(npRoute, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4) })
            c.addView(View(this), Ui.lp(-1, 0, 1f))
            wrap.addView(c, Ui.lp(0, -1, 1.1f))
        }
        np.addView(wrap, Ui.flp(-1, -1))
        root.addView(np, Ui.flp(-1, -1))
    }

    private fun showNp(anim: Boolean) {
        if (Mq.current() == null) return
        hideKeyboard()
        if (np.visibility != View.VISIBLE) {
            np.visibility = View.VISIBLE
            if (anim) {
                np.translationY = root.height.toFloat().coerceAtLeast(dp(400).toFloat())
                np.animate().translationY(0f).setDuration(220).start()
            } else {
                np.translationY = 0f
            }
        }
        lightBars(false)
        updatePlayer()
    }

    private fun hideNp() {
        if (np.visibility != View.VISIBLE) return
        np.animate().translationY(root.height.toFloat()).setDuration(200).withEndAction {
            np.visibility = View.GONE
            np.translationY = 0f
        }.start()
        lightBars(!Ui.dark)
    }

    /** 다음 곡 목록 (누르면 그 곡으로, ✕ 빼기) */
    private fun openQueue() {
        Sheet.open(this, "다음 곡") { c, d ->
            val opts = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(2), dp(16), dp(10)) }
            val radio = Ui.pill(this, "🔁", "이어 듣기 " + (if (Prefs.mRadio) "켬" else "끔"), (if (Prefs.mRadio) Ui.blueSoft else Ui.soft)) {}
            radio.setOnClickListener {
                Prefs.mRadio = !Prefs.mRadio
                Mq.radioChanged()
                d.dismiss()
                openQueue()
            }
            opts.addView(radio, pillLp())
            if (Mq.upNext().isNotEmpty()) opts.addView(Ui.pill(this, "🧹", "다음 곡 비우기") {
                d.dismiss()
                Mq.upNext().asReversed().forEach { Mq.removeAt(it.first) }
            }, pillLp())
            c.addView(opts)
            Mq.current()?.let { cur ->
                c.addView(Ui.tv(this, "지금 재생 중", 13f, Ui.fg2, Ui.semi(this)).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) })
                c.addView(queueRow(cur, -1, d, null))
            }
            val next = Mq.upNext()
            val label = if (next.isEmpty()) (if (Prefs.mRadio) "곧 비슷한 곡을 이어 붙여요" else "다음 곡이 없어요") else "다음 곡 ${next.size}곡"
            c.addView(Ui.tv(this, label, 13f, Ui.fg2, Ui.semi(this)).apply { setPadding(dp(20), dp(12), dp(20), dp(4)) })
            val list = Ui.lin(this)
            c.addView(list)
            Fill.list(list, next, 20, 20) { (p, v) -> queueRow(v, p, d, list) }
        }
    }

    private fun queueRow(v: Vid, p: Int, d: Dialog, list: LinearLayout?): View {
        val r = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(dp(16), dp(6), dp(6), dp(6)) }
        val iv = artView(dp(5).toFloat())
        Img.load(iv, Yt.art(v), 120)
        r.addView(iv, Ui.lp(dp(42), dp(42)))
        val tx = Ui.lin(this).apply { setPadding(dp(12), 0, dp(4), 0) }
        tx.addView(Ui.tv(this, v.title, 14.5f, if (p < 0) ACC else Ui.fg, Ui.semi(this), 1))
        tx.addView(Ui.tv(this, v.channel, 12.5f, Ui.fg2, null, 1), Ui.lp(-1, -2).apply { topMargin = dp(3) })
        r.addView(tx, Ui.lp(0, -2, 1f))
        if (p >= 0) {
            r.addView(Ui.icon(this, R.drawable.ic_close, Ui.fg3, 40, 12, "빼기") {
                Mq.removeAt(p)
                d.dismiss()
                openQueue()
            })
            if (list != null) r.addView(dragHandle(r, list, p, d))
            Ui.press(r, null, 0f)
            r.setOnClickListener {
                d.dismiss()
                Mq.jump(p)
            }
        }
        return r
    }

    /** 다음 곡 순서 바꾸기: ≡ 를 잡고 위아래로 (애플 뮤직·멜론처럼) */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun dragHandle(row: View, list: LinearLayout, p: Int, d: Dialog): View {
        val h = ImageView(this).apply {
            setImageResource(R.drawable.ic_drag)
            imageTintList = ColorStateList.valueOf(Ui.fg3)
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            contentDescription = "끌어서 순서 바꾸기"
        }
        h.layoutParams = Ui.lp(dp(44), dp(44))
        var y0 = 0f
        var start = 0
        var target = 0
        var bg: android.graphics.drawable.Drawable? = null
        h.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    y0 = e.rawY
                    start = list.indexOfChild(row)
                    target = start
                    bg = row.background
                    row.elevation = dp(6).toFloat()
                    row.setBackgroundColor(Ui.soft)
                    row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - y0
                    row.translationY = dy
                    val hgt = row.height.coerceAtLeast(1)
                    target = (start + Math.round(dy / hgt)).coerceIn(0, list.childCount - 1)
                    // 끌고 가는 자리만큼 다른 줄이 비켜남
                    for (k in 0 until list.childCount) {
                        val o = list.getChildAt(k)
                        if (o === row) continue
                        val shift = when {
                            k in (start + 1)..target -> -hgt
                            k in target until start -> hgt
                            else -> 0
                        }.toFloat()
                        if (o.translationY != shift) o.animate().translationY(shift).setDuration(110).start()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    for (k in 0 until list.childCount) list.getChildAt(k).let {
                        it.animate().cancel()
                        it.translationY = 0f
                    }
                    row.elevation = 0f
                    row.background = bg
                    if (target != start && start >= 0) {
                        Mq.move(p, p + (target - start))
                        d.dismiss()
                        openQueue()
                    }
                }
            }
            true
        }
        return h
    }

    // ── 플레이어 → 화면 ──
    private val playerUi = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updatePlayer()
        override fun onPlaybackStateChanged(playbackState: Int) = updatePlayer()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = updatePlayer()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = updatePlayer()
    }

    private var shownCur: String? = null

    /** 라디오 편성(지금 방송)을 새로 받으면: 라디오 탭 칸·지금 재생 화면 (다른 스레드에서 옴) */
    private val onShows: () -> Unit = {
        main.post {
            if (!isDestroyed) {
                if (tab == Tab.RADIO) renderRadio()
                updatePlayer()
            }
        }
    }

    /** 라디오에서 나온 곡이 늘면: 라디오 탭 '라디오에서 나온 곡'·그 목록 화면 (메인 스레드) */
    private val onHeard: () -> Unit = {
        if (!isDestroyed) {
            if (tab == Tab.RADIO) renderRadio()
            if (detailKey == K_ONAIR) refreshDetail()
        }
    }

    private val onQueue: () -> Unit = {
        updatePlayer()
        // 곡이 바뀌면 보고 있는 목록의 지금 곡 표시(♪)도 (재생·멈춤만 바뀔 때는 다시 그리지 않음)
        val cur = Mq.current()?.id
        // 라디오 탭: 듣는 방송 테두리·최근 들은 방송 (바뀐 게 없으면 그리지 않음)
        if (tab == Tab.RADIO) renderRadio()
        if (cur != shownCur) {
            shownCur = cur
            // 최근 들은 곡은 듣는 곡이 맨 위로 올라가 목록이 뒤섞이므로 보고 있는 동안은 그대로
            if (detailKey != null && detailKey != K_RECENT) refreshDetail()
        }
    }

    private val onPrefs: () -> Unit = {
        updateLike()
        when (tab) {
            Tab.HOME -> renderHome(false)
            Tab.LIB -> renderLib()
            else -> {}
        }
        if (detailKey != null) refreshDetail()
    }

    private fun playing(): Boolean {
        val pl = Hub.peek() ?: return false
        return pl.isPlaying || (pl.playWhenReady && pl.playbackState == Player.STATE_BUFFERING)
    }

    private fun durMs(): Long {
        val pl = Hub.peek()
        val d = if (pl != null && pl.mediaItemCount > 0) pl.duration else -1L
        if (d > 0) return d
        return maxOf(0L, (Mq.current()?.duration ?: 0L) * 1000)
    }

    private fun posMs(): Long {
        val pl = Hub.peek()
        return if (pl != null && pl.mediaItemCount > 0) pl.currentPosition else Mq.savedPosition()
    }

    private fun updatePlayer() {
        val v = Mq.current()
        mini.visibility = if (v == null) View.GONE else View.VISIBLE
        if (v == null) {
            if (np.visibility == View.VISIBLE) hideNp()
            return
        }
        val on = playing()
        val live = Radio.isRadio(v)
        val icon = if (on) R.drawable.ic_pause else R.drawable.ic_play
        miniPlay.setImageResource(icon)
        miniPlay.contentDescription = if (on) "일시정지" else "재생"
        npPlay.setImageResource(icon)
        npPlay.contentDescription = if (on) "일시정지" else "재생"
        // 라디오: 제목 = 지금 방송(프로그램), 부제 = 방송 이름 · 방송 시간 (편성 정보가 없는 방송은 방송 이름)
        val show = if (live) RadioNow.get(v.id) else null
        // 라디오에서 지금 나오는 곡 (MBC·SBS)
        val song = if (live) RadioSong.get(v.id) else null
        val title = show?.title ?: v.title
        if (miniTitle.text.toString() != title) miniTitle.text = title
        miniSub.text = when {
            song != null -> "♪ ${song.line()}"
            show != null -> "${v.title} · ${show.range()}"
            live -> "실시간 · ${v.channel}"
            else -> v.channel
        }
        if (miniArt.tag != Yt.art(v)) Img.load(miniArt, Yt.art(v), 160)
        if (npTitle.text.toString() != title) npTitle.text = title
        npSub.text = when {
            show != null -> "${v.title} · 실시간 방송 중"
            live -> "실시간 · ${v.channel}"
            else -> v.channel
        }
        val status = if (live) RadioTap.status(v.id) else null
        npFind.visibility = if (live && RadioTap.usable(v.id)) View.VISIBLE else View.GONE
        npFind.text = if (live && RadioTap.busy(v.id)) "듣는 중…" else "곡 찾기"
        val songLine = status ?: song?.let { "♪ ${it.line()}  ›" }
        if (songLine == null) npSong.visibility = View.GONE
        else {
            if (npSong.text.toString() != songLine) npSong.text = songLine
            npSong.contentDescription = status ?: "지금 나오는 곡 ${song?.line()} — 누르면 라디오에서 나온 곡"
            npSong.visibility = View.VISIBLE
        }
        if (npLive != live) {
            npLive = live
            npMode(live)
        }
        if (live) npSleepT.text = if (Hub.sleepAt > 0) "잠자기 · ${sleepLabel()}" else "잠자기"
        npShuffle.alpha = if (Mq.shuffle) 1f else 0.45f
        npShuffle.imageTintList = ColorStateList.valueOf(if (Mq.shuffle) ACC_LIGHT else Color.WHITE)
        npRepeat.setImageResource(if (Mq.repeat == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        npRepeat.alpha = if (Mq.repeat > 0) 1f else 0.45f
        npRepeat.imageTintList = ColorStateList.valueOf(if (Mq.repeat > 0) ACC_LIGHT else Color.WHITE)
        updateLike()
        if (np.visibility == View.VISIBLE && npArtFor != npArtKey(v)) loadNpArt(v)
        // 가사는 지금 재생 중을 열면 미리 받아 둠 (아래 두 줄 미리 보기·가사 화면)
        if (np.visibility == View.VISIBLE && lyrFor != v.id) loadLyrics()
        // 멈추면 앨범아트가 살짝 작아짐 (애플 뮤직처럼 — 멈춘 걸 한눈에)
        val scale = if (on) 1f else 0.92f
        if (np.visibility == View.VISIBLE && kotlin.math.abs(npArtWrap.scaleX - scale) > 0.001f) {
            npArtWrap.animate().scaleX(scale).scaleY(scale).setDuration(260).start()
        }
        updateRoute()
        if (Mq.abA >= 0) {
            npAb.text = "구간 반복 ${fmt(Mq.abA)}~${fmt(Mq.abB)} ✕"
            npAb.visibility = View.VISIBLE
        } else {
            npAb.visibility = View.GONE
        }
        updateAbLabel()
        updateProgress()
        if (started) tick()
    }

    private fun liveProgress() {
        val show = RadioNow.get(Mq.current()?.id)
        val now = System.currentTimeMillis()
        val f = if (show == null) 0f else ((now - show.start).toFloat() / (show.end - show.start)).coerceIn(0f, 1f)
        val w = miniBarWrap.width
        val bw = (w * f).toInt()
        if (miniBar.layoutParams.width != bw) miniBar.layoutParams = (miniBar.layoutParams as FrameLayout.LayoutParams).apply { width = bw }
        if (np.visibility != View.VISIBLE) return
        if (show == null) {
            npSeek.visibility = View.INVISIBLE
            npDur.visibility = View.INVISIBLE
            if (npPos.tag != "live") {
                npPos.tag = "live"
                val sb = android.text.SpannableStringBuilder("●  실시간 방송")
                sb.setSpan(android.text.style.ForegroundColorSpan(0xFFFF5252.toInt()), 0, 1, 0)
                npPos.text = sb
            }
            return
        }
        npSeek.visibility = View.VISIBLE
        npSeek.isEnabled = false
        npSeek.progress = (f * 1000).toInt()
        npDur.visibility = View.VISIBLE
        val label = "●  ${RadioNow.hm(show.start)} 시작"
        if (npPos.tag != label) {
            npPos.tag = label
            val sb = android.text.SpannableStringBuilder(label)
            sb.setSpan(android.text.style.ForegroundColorSpan(0xFFFF5252.toInt()), 0, 1, 0)
            npPos.text = sb
        }
        npDur.text = "${RadioNow.hm(show.end)} 끝"
    }

    /** 지금 재생 화면: 노래 / 실시간 라디오 (라디오는 되감기·반복·가사·좋아요가 없음) */
    private fun npMode(live: Boolean) {
        val song = if (live) View.GONE else View.VISIBLE
        npLike.visibility = song
        npAdd.visibility = song
        npMix.visibility = song
        npSeek.visibility = if (live) View.INVISIBLE else View.VISIBLE
        npShuffle.visibility = if (live) View.INVISIBLE else View.VISIBLE
        npRepeat.visibility = if (live) View.INVISIBLE else View.VISIBLE
        npSongBtns.visibility = song
        npRadioBtns.visibility = if (live) View.VISIBLE else View.GONE
        npDur.visibility = if (live) View.INVISIBLE else View.VISIBLE
        npSeek.isEnabled = !live
        npPos.tag = null
        if (live) {
            if (lyrPanel.visibility == View.VISIBLE) toggleLyrics()
            npLyric.visibility = View.GONE
            liveProgress()
        }
    }

    // ── 손동작 ──
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop }

    /** 화면 좌표가 뷰 안에 있는지 */
    private fun inside(v: View, e: MotionEvent): Boolean {
        if (v.visibility != View.VISIBLE || !v.isShown) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return e.rawX >= loc[0] && e.rawX <= loc[0] + v.width && e.rawY >= loc[1] && e.rawY <= loc[1] + v.height
    }

    /** 지금 재생 중: 아래로 끌어내리면 닫힘 (재생 위치 막대·가사 칸에서 시작하면 그대로) */
    private inner class DragDown(c: android.content.Context) : FrameLayout(c) {
        private var x0 = 0f
        private var y0 = 0f
        private var dragging = false
        private var blocked = false

        private fun begin(e: MotionEvent) {
            x0 = e.rawX
            y0 = e.rawY
            dragging = false
            blocked = inside(npSeek, e) || (lyrPanel.visibility == View.VISIBLE && inside(lyrPanel, e))
        }

        private fun check(e: MotionEvent): Boolean {
            if (blocked || dragging) return dragging
            val dx = e.rawX - x0
            val dy = e.rawY - y0
            if (dy > slop * 2 && dy > kotlin.math.abs(dx) * 1.5f) dragging = true
            return dragging
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(e)
                MotionEvent.ACTION_MOVE -> return check(e)
            }
            return false
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(e)
                MotionEvent.ACTION_MOVE -> if (check(e)) translationY = (e.rawY - y0).coerceAtLeast(0f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    if (translationY > height * 0.2f) hideNp() else animate().translationY(0f).setDuration(180).start()
                }
            }
            return true
        }
    }

    /** 왼쪽·오른쪽으로 밀면 다음·이전 곡 (skip: true = 다음) */
    private fun swipeSkip(v: View, next: Boolean) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val w = v.width.toFloat().coerceAtLeast(1f)
        v.animate().translationX(if (next) -w else w).alpha(0f).setDuration(140).withEndAction {
            if (next) Mq.next() else Mq.prev()
            v.translationX = if (next) w * 0.35f else -w * 0.35f
            v.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }.start()
    }

    /** 앨범아트: 좌우로 밀면 곡 넘기기, 누르면 가사 */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun artGestures(v: View) {
        var x0 = 0f
        var y0 = 0f
        var horiz = false
        var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX
                    y0 = e.rawY
                    horiz = false
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0
                    val dy = e.rawY - y0
                    if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) moved = true
                    if (!horiz && kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        horiz = true
                        v.parent.requestDisallowInterceptTouchEvent(true)
                    }
                    if (horiz) {
                        v.translationX = dx
                        v.alpha = 1f - minOf(0.5f, kotlin.math.abs(dx) / v.width.coerceAtLeast(1))
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - x0
                    when {
                        horiz && kotlin.math.abs(dx) > v.width * 0.25f -> swipeSkip(v, dx < 0)
                        horiz -> v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                        !moved -> toggleLyrics()
                    }
                }
                MotionEvent.ACTION_CANCEL -> v.animate().translationX(0f).alpha(1f).setDuration(160).start()
            }
            true
        }
    }

    /** 작은 플레이어: 좌우로 밀면 곡 넘기기, 위로 밀거나 누르면 크게 */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun miniGestures(v: View) {
        var x0 = 0f
        var y0 = 0f
        var mode = 0
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX
                    y0 = e.rawY
                    mode = 0
                    v.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0
                    val dy = e.rawY - y0
                    if (mode == 0) {
                        if (kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            mode = 1
                            v.isPressed = false
                        } else if (-dy > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                            mode = 2
                            v.isPressed = false
                        }
                    }
                    if (mode == 1) {
                        v.translationX = dx
                        v.alpha = 1f - minOf(0.6f, kotlin.math.abs(dx) / v.width.coerceAtLeast(1))
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    val dx = e.rawX - x0
                    val dy = e.rawY - y0
                    when (mode) {
                        1 -> if (kotlin.math.abs(dx) > v.width * 0.25f) swipeSkip(v, dx < 0) else v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                        2 -> if (-dy > dp(24)) showNp(true)
                        else -> v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                }
            }
            true
        }
    }

    /** 소리가 나가는 곳 바꾸기 (이어폰 먼저) */
    private fun routeMenu() {
        Sheet.open(this, AudioOut.route().third) { c, d ->
            Sheet.row(this, c, "🎧", "이어폰이 있으면 이어폰으로", if (Prefs.earphone) "켬" else "끔") {
                d.dismiss()
                Prefs.earphone = !Prefs.earphone
                AudioOut.apply()
                snack(if (Prefs.earphone) "이어폰이 연결돼 있으면 이어폰으로 들려 드려요" else "폰이 고른 곳으로 들려 드려요", "🎧")
            }
        }
    }

    private val onRoute: () -> Unit = { runOnUiThread { updateRoute() } }

    private fun updateRoute() {
        // 소리 나가는 곳 · 지금 받는 음질 (예: 이어폰으로 듣고 있어요 · Opus 160kbps)
        val q = Mq.current()?.id?.let { Yt.audioLabel[it] }
        val t = AudioOut.route().third + (if (q != null) " · $q" else "")
        if (npRoute.text.toString() != t) npRoute.text = t
    }

    // ── 가사 ──
    private fun buildLyrics(): View {
        lyrPanel = Ui.lin(this).apply { visibility = View.GONE }
        lyrScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(36))
        }
        lyrBox = Ui.lin(this).apply { setPadding(dp(2), dp(10), dp(2), dp(60)) }
        lyrScroll.addView(lyrBox, ViewGroup.LayoutParams(-1, -2))
        // 손으로 넘기면 3초 동안은 저절로 따라가지 않음
        lyrScroll.setOnTouchListener { _, _ ->
            lyrTouchAt = android.os.SystemClock.uptimeMillis()
            false
        }
        lyrPanel.addView(lyrScroll, Ui.lp(-1, 0, 1f))
        val bar = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(6), 0, 0) }
        lyrInfo = Ui.tv(this, "", 11.5f, 0x99FFFFFF.toInt(), null, 1)
        bar.addView(lyrInfo, Ui.lp(0, -2, 1f))
        lyrAb = Ui.tv(this, "구간 반복", 12.5f, Color.WHITE, Ui.semi(this), 1).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            Ui.press(this, Ui.rect(0x26FFFFFF, dp(15).toFloat()), dp(15).toFloat())
            setOnClickListener { abButton() }
        }
        bar.addView(lyrAb)
        lyrPanel.addView(bar)
        return lyrPanel
    }

    private fun toggleLyrics() {
        val on = lyrPanel.visibility != View.VISIBLE
        if (on && Radio.isRadio(Mq.current())) return
        lyrPanel.visibility = if (on) View.VISIBLE else View.GONE
        npArtWrap.visibility = if (on) View.INVISIBLE else View.VISIBLE
        lyrLabel.text = if (on) "앨범아트" else "가사"
        lyrCur = -1
        previewIdx = -2
        if (on) loadLyrics()
        updateLyrics(true)
        tick()
    }

    private fun lyrMsg(t: String) {
        lyrBox.removeAllViews()
        lyrBox.addView(Ui.tv(this, t, 15f, 0xB3FFFFFF.toInt(), Ui.semi(this)).apply { setPadding(dp(4), dp(24), dp(4), 0) })
    }

    private fun loadLyrics() {
        val v = Mq.current() ?: return
        if (lyrFor == v.id) return
        // 실시간 라디오는 가사가 없음
        if (Radio.isRadio(v)) {
            lyrFor = v.id
            lyr = null
            npLyric.visibility = View.GONE
            return
        }
        lyr = null
        lyrCur = -1
        previewIdx = -2
        npLyric.visibility = View.GONE
        lyrInfo.text = ""
        if (Resolve.pending(v)) {
            lyrFor = null
            lyrMsg("노래를 찾는 중…")
            return
        }
        lyrFor = v.id
        lyrMsg("가사를 찾는 중…")
        val dur = (durMs() / 1000).takeIf { it > 0 } ?: v.duration
        Yt.io.execute {
            val r = try { Lyrics.get(v, dur) } catch (_: Throwable) { null }
            main.post {
                if (isDestroyed || lyrFor != v.id) return@post
                lyr = r
                lyrBox.removeAllViews()
                if (r == null || r.lines.all { it.text.isBlank() }) {
                    lyrMsg("이 곡의 가사를 찾지 못했어요")
                    return@post
                }
                lyrInfo.text = (if (r.synced) "실시간 가사 · " else "가사 · ") + r.source
                r.lines.forEachIndexed { i, l -> lyrBox.addView(lyricLine(i, l, r.synced)) }
                lyrScroll.scrollTo(0, 0)
                updateLyrics(true)
            }
        }
    }

    private fun lyricLine(i: Int, l: Lyrics.Line, synced: Boolean): View =
        Ui.tv(this, l.text.ifBlank { " " }, 19f, if (synced) 0x66FFFFFF else 0xD9FFFFFF.toInt(), Ui.semi(this)).apply {
            setPadding(dp(4), dp(7), dp(4), dp(7))
            setLineSpacing(0f, 1.15f)
            if (synced) {
                Ui.press(this, null, dp(8).toFloat())
                setOnClickListener {
                    Hub.peek()?.seekTo(l.ms)
                    lyrTouchAt = 0
                }
                setOnLongClickListener {
                    abLine(i)
                    true
                }
            }
        }

    private var previewIdx = -2

    /** 지금 부르는 줄을 밝게, 가운데쯤으로 (가사 화면) · 앨범아트 아래 두 줄 미리 보기 */
    private fun updateLyrics(jump: Boolean = false) {
        val r = lyr
        val panel = lyrPanel.visibility == View.VISIBLE
        if (r == null || !r.synced) {
            npLyric.visibility = View.GONE
            previewIdx = -2
            return
        }
        val p = posMs() + 250
        var idx = -1
        for (k in r.lines.indices) if (r.lines[k].ms <= p) idx = k else break
        if (!panel) {
            npLyric.visibility = View.VISIBLE
            if (idx != previewIdx || jump) {
                previewIdx = idx
                val cur = r.lines.getOrNull(idx)?.text?.takeIf { it.isNotBlank() } ?: "♪"
                val next = (idx + 1 until r.lines.size).map { r.lines[it].text }.firstOrNull { it.isNotBlank() }.orEmpty()
                val sb = android.text.SpannableStringBuilder(cur)
                sb.setSpan(android.text.style.ForegroundColorSpan(Color.WHITE), 0, sb.length, 0)
                if (next.isNotEmpty()) {
                    val st = sb.length
                    sb.append("\n").append(next)
                    sb.setSpan(android.text.style.ForegroundColorSpan(0x80FFFFFF.toInt()), st, sb.length, 0)
                }
                npLyric.text = sb
            }
            return
        }
        npLyric.visibility = View.GONE
        if (lyrBox.childCount != r.lines.size) return
        if (idx == lyrCur && !jump) return
        (lyrBox.getChildAt(lyrCur) as? TextView)?.setTextColor(0x66FFFFFF)
        lyrCur = idx
        val tv = lyrBox.getChildAt(idx) as? TextView ?: return
        tv.setTextColor(Color.WHITE)
        if (android.os.SystemClock.uptimeMillis() - lyrTouchAt > 3000) {
            val y = (tv.top + tv.height / 2 - lyrScroll.height * 0.4f).toInt().coerceAtLeast(0)
            if (jump) lyrScroll.scrollTo(0, y) else lyrScroll.smoothScrollTo(0, y)
        }
    }

    // ── 구간 반복 ──
    private fun abButton() {
        if (Mq.abA >= 0) {
            Mq.setAb(-1, -1)
            abPendingA = -1
            snack("구간 반복을 껐어요", "🔁")
            return
        }
        val p = posMs()
        if (abPendingA < 0 || abPendingFor != Mq.current()?.id) {
            abPendingA = p
            abPendingFor = Mq.current()?.id
            snack("${fmt(p)}부터 — 끝낼 곳에서 한 번 더 눌러 주세요", "🔁")
            updateAbLabel()
            return
        }
        if (p <= abPendingA + 1000) {
            snack("끝 지점은 시작보다 뒤여야 해요", "🔁")
            return
        }
        Mq.setAb(abPendingA, p)
        snack("${fmt(abPendingA)}~${fmt(p)} 구간을 되풀이해요", "🔁")
        abPendingA = -1
    }

    /** 가사 줄을 길게 눌러 시작 줄 → 끝 줄 */
    private fun abLine(i: Int) {
        val r = lyr ?: return
        val line = r.lines.getOrNull(i) ?: return
        when {
            Mq.abA >= 0 -> {
                Mq.setAb(-1, -1)
                snack("구간 반복을 껐어요", "🔁")
            }
            abPendingA < 0 || abPendingFor != Mq.current()?.id -> {
                abPendingA = line.ms
                abPendingFor = Mq.current()?.id
                snack("이 줄부터 — 끝낼 줄을 길게 눌러 주세요", "🔁")
            }
            else -> {
                val end = r.lines.getOrNull(i + 1)?.ms ?: durMs()
                if (end <= abPendingA + 1000) {
                    snack("끝 줄은 시작 줄보다 뒤여야 해요", "🔁")
                } else {
                    Mq.setAb(abPendingA, end)
                    snack("${fmt(abPendingA)}~${fmt(end)} 구간을 되풀이해요", "🔁")
                    abPendingA = -1
                }
            }
        }
        updateAbLabel()
    }

    private fun updateAbLabel() {
        val pending = abPendingA >= 0 && abPendingFor == Mq.current()?.id
        lyrAb.text = when {
            Mq.abA >= 0 -> "반복 끄기"
            pending -> "끝 지점 정하기"
            else -> "구간 반복"
        }
        lyrAb.setTextColor(if (Mq.abA >= 0 || pending) ACC_LIGHT else Color.WHITE)
    }

    private fun updateLike() {
        val v = Mq.current() ?: return
        val on = Prefs.isLiked(v.id)
        npLike.setImageResource(if (on) R.drawable.ic_heart else R.drawable.ic_heart_o)
        npLike.imageTintList = ColorStateList.valueOf(if (on) 0xFFFF6B81.toInt() else Color.WHITE)
        npLike.contentDescription = if (on) "좋아요 취소" else "좋아요"
    }

    /** 큰 앨범아트 + 그 색으로 배경 (정사각 그림이 없으면 영상 썸네일 가운데) */
    /** 재생 화면 그림 열쇠 — 라디오는 프로그램이 바뀌면 그림도 (프로그램 그림이 없으면 방송 그림) */
    private fun npArtKey(v: Vid): String = if (Radio.isRadio(v)) v.id + "|" + radioArt(v).orEmpty() else v.id

    /** 라디오 재생 화면 그림: 지금 곡 앨범 그림(SBS) → 프로그램 그림 → (없으면 null = 방송 그림) */
    private fun radioArt(v: Vid): String? = RadioSong.get(v.id)?.image ?: RadioNow.get(v.id)?.image

    private fun loadNpArt(v: Vid) {
        val key = npArtKey(v)
        npArtFor = key
        npArt.setImageDrawable(null)
        val big = (if (Radio.isRadio(v)) radioArt(v) else null) ?: Yt.art(v, true)
        val small = Yt.art(v)
        Yt.io.execute {
            val b: Bitmap? = (if (big !in badArt) Img.get(big, 720) else null) ?: run {
                if (big != small) synchronized(badArt) { badArt.add(big) }
                Img.get(small, 480)
            }
            val tint = b?.let { avgColor(it) }
            main.post {
                if (isDestroyed || npArtFor != key) return@post
                if (b != null) {
                    npArt.alpha = 0f
                    npArt.setImageBitmap(b)
                    npArt.animate().alpha(1f).setDuration(180).start()
                }
                np.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(tint ?: 0xFF2A2A2A.toInt(), 0xFF121212.toInt()))
            }
        }
    }

    /** 그림의 대표 색 (어둡게 눌러서 흰 글자가 잘 보이게) */
    private fun avgColor(b: Bitmap): Int = try {
        val s = Bitmap.createScaledBitmap(b, 1, 1, true)
        val c = s.getPixel(0, 0)
        if (s !== b) s.recycle()
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[1] = minOf(hsv[1] * 1.1f, 0.75f)
        hsv[2] = minOf(hsv[2], 0.42f).coerceAtLeast(0.16f)
        Color.HSVToColor(hsv)
    } catch (_: Throwable) {
        0xFF2A2A2A.toInt()
    }

    private fun updateProgress() {
        // 실시간 라디오: 막대 = 지금 방송(프로그램)이 얼마나 지났는지 (시작~끝 시각), 편성 정보가 없으면 막대 없이 '실시간 방송'
        if (npLive == true) {
            liveProgress()
            return
        }
        val d = durMs()
        val p = posMs()
        val f = if (d > 0) (p.toFloat() / d).coerceIn(0f, 1f) else 0f
        val w = miniBarWrap.width
        if (w > 0) miniBar.layoutParams = (miniBar.layoutParams as FrameLayout.LayoutParams).apply { width = (w * f).toInt() }
        else miniBarWrap.post { if (miniBarWrap.width > 0) updateProgress() }
        miniBar.requestLayout()
        if (np.visibility == View.VISIBLE && !seeking) {
            npSeek.progress = (f * 1000).toInt()
            npPos.text = fmt(p)
            npDur.text = if (d > 0) fmt(d) else "-:--"
            updateLyrics()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            val fast = np.visibility == View.VISIBLE && lyr?.synced == true
            if (started && playing()) main.postDelayed(this, if (fast) 200L else if (np.visibility == View.VISIBLE) 500L else 1000L)
        }
    }

    private fun tick() {
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    private fun fmt(ms: Long): String {
        val s = maxOf(0L, ms / 1000)
        val h = s / 3600
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, (s % 3600) / 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    // ── 기타 ──
    @Suppress("DEPRECATION")
    private fun lightBars(light: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) m else 0, m)
        } else {
            val base = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            window.decorView.systemUiVisibility = base or (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
    }

    /** 아래 알림 — action이 있으면 오른쪽에 누르는 글자 (예: 바꾸기) */
    fun snack(msg: String, emoji: String? = null, action: String? = null, onAction: (() -> Unit)? = null) {
        lastSnack?.let { root.removeView(it) }
        val box = Ui.lin(this, false, Gravity.CENTER_VERTICAL).apply {
            background = Ui.rect(0xF2191F28.toInt(), dp(14).toFloat())
            setPadding(dp(16), dp(12), dp(18), dp(12))
            elevation = dp(6).toFloat()
        }
        lastSnack = box
        if (emoji != null) box.addView(Ui.emo(this, emoji, 17f), Ui.lp(-2, -2).apply { marginEnd = dp(8) })
        box.addView(Ui.tv(this, msg, 14f, Color.WHITE, Ui.semi(this), 3), Ui.lp(-2, -2, 1f))
        if (action != null && onAction != null) {
            box.addView(Ui.tv(this, action, 14f, 0xFF64A8FF.toInt(), Ui.semi(this)).apply {
                setPadding(dp(14), dp(4), 0, dp(4))
                setOnClickListener {
                    onAction()
                    root.removeView(box)
                    if (lastSnack === box) lastSnack = null
                }
            })
        }
        val npOpen = np.visibility == View.VISIBLE
        val below = if (npOpen) dp(80) else dp(57) + (if (mini.visibility == View.VISIBLE) dp(62) else 0)
        root.addView(box, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = insetBottom + below + dp(12)
            leftMargin = dp(16)
            rightMargin = dp(16)
        })
        box.alpha = 0f
        box.animate().alpha(1f).setDuration(150).start()
        main.postDelayed({
            if (lastSnack === box) box.animate().alpha(0f).setDuration(200).withEndAction {
                root.removeView(box)
                if (lastSnack === box) lastSnack = null
            }.start()
        }, if (action != null) 6000 else 2600)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            np.visibility == View.VISIBLE -> hideNp()
            detail != null -> closeDetail()
            tab == Tab.SEARCH -> closeSearch()
            tab != Tab.HOME -> selectTab(Tab.HOME)
            else -> super.onBackPressed()
        }
    }

    private fun dp(v: Int) = Ui.dp(this, v)

    /** 주어진 폭·높이 중 작은 쪽에 맞춘 정사각 틀 */
    private class Square(c: android.content.Context) : FrameLayout(c) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val s = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || h == 0) w else minOf(w, h)
            val spec = MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)
            super.onMeasure(spec, spec)
        }
    }

    companion object {
        /** 깃털뮤직 보라 */
        const val REQ_MIC = 71
        const val ACC = 0xFF7950F2.toInt()
        /** 라디오 즐겨찾기 묶음 (재생 목록 출처) */
        const val RADIO_FAV = "radio:fav"
        const val ACC_LIGHT = 0xFFB197FC.toInt()
        const val K_LIKED = "liked"
        const val K_RECENT = "recent"
        const val K_PL = "pl:"
        /** 라디오에서 나온 곡 */
        const val K_ONAIR = "onair"
        /** 지금 재생 중 화면에서 연 메뉴 */
        const val K_NOW = "now"
    }
}
