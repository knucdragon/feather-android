package com.featherx.tube

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.text.Html
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.schabi.newpipe.extractor.stream.StreamSegment
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * 영상 보기 화면 — 유튜브 앱처럼
 * 위: 플레이어(16:9) / 아래: 제목·조회수 · 채널·구독 · 칩(소리만·속도·공유·웹으로) · 소리 나가는 곳 · 설명 · 다음 동영상
 * 넓은 화면(오토·태블릿 가로)은 왼쪽 플레이어+정보, 오른쪽 다음 동영상
 * 폰을 눕히면 전체 화면, 뒤로 가기는 아래 작은 플레이어로
 */
class Watch(private val a: MainActivity) {
    enum class Mode { HIDDEN, EXPANDED, MINI, FULL }

    val root = FrameLayout(a)
    val pv = PlayerView(a)
    private val playerBox = Ratio(a)
    private val poster = ImageView(a)
    private val spinner = ProgressBar(a)
    private val errorBox = Ui.lin(a, true, Gravity.CENTER)
    private val errorText = Ui.tv(a, "", 13f, 0xFFDDDDDD.toInt(), null, 3)
    private val infoCol = Ui.lin(a)
    private val relHeader = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val relCol = Ui.lin(a)
    private val titleTv = Ui.tv(a, "", 17f, Ui.fg, Ui.semi(a), 2)
    private val metaTv = Ui.tv(a, "", 12.5f, Ui.fg2, null, 2)
    private val chanAvatar = ImageView(a)
    private val chanName = Ui.tv(a, "", 15f, Ui.fg, Ui.semi(a), 1)
    private val chanSubs = Ui.tv(a, "", 12f, Ui.fg2, null, 1)
    private val subBtn = Ui.tv(a, "구독", 14f, Ui.bg, Ui.semi(a))
    private val chips = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val routeBox = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val routeEmoji = Ui.emo(a, "📱", 18f)
    private val routeText = Ui.tv(a, "", 13f, Ui.fg, Ui.semi(a), 2)
    private val descTv = Ui.tv(a, "", 13.5f, Ui.fg, null)
    private val autoSw = Switch(a)
    private val gestures = PlayerGestures(a, pv)
    private val comments = Comments(a, { onLink(it) }, { seekTo(it) }, { placeComments() }, {})
    // 플레이어 위 막대 (유튜브처럼: ⌄ 접기 · 전체 화면 제목 · CC · ⚙)
    private val topBar = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val topDown = Ui.icon(a, R.drawable.ic_down, Color.WHITE, desc = "접기") { if (mode == Mode.FULL) exitFull() else collapse() }
    private val topTitle = Ui.tv(a, "", 15f, Color.WHITE, Ui.semi(a), 1)
    private val ccIcon = Ui.icon(a, R.drawable.ic_cc, Color.WHITE, desc = "자막") { toggleCc() }
    private val ccBar = View(a)
    private val chapBox = Ui.lin(a)
    private var chapters: List<StreamSegment> = emptyList()
    /** 자막을 막 켰거나 바꿈 → 받아 붙으면 알려 줌 */
    private var ccAsked = false

    var mode = Mode.HIDDEN
        private set
    var cur: Vid? = null
        private set
    private var si: StreamInfo? = null
    private var related: List<Vid> = emptyList()
    private var token = 0
    private var fullByRotate = false
    private var layoutKey = ""
    private var audioMode = false
    private var insetTop = 0
    private var insetBottom = 0

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val m = mediaItem ?: return
            if (mode != Mode.HIDDEN && m.mediaId != cur?.id) follow(Hub.vidOf(m))
            a.updateMini()
        }

        override fun onPlaybackStateChanged(state: Int) {
            spinner.visibility = if (state == Player.STATE_BUFFERING && poster.visibility == View.VISIBLE) View.VISIBLE else View.GONE
            a.updateMini()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            pv.keepScreenOn = isPlaying
            a.updateMini()
            if (isPlaying) errorBox.visibility = View.GONE
        }
    }
    /** 첫 화면이 그려진 영상이 지금 보는 영상이면 썸네일을 걷음 */
    private val onFrame: (String) -> Unit = { id ->
        if (id == cur?.id) {
            if (!audioMode) poster.visibility = View.GONE
            spinner.visibility = View.GONE
        }
    }
    private val onSub: (String, String?) -> Unit = { id, label ->
        if (ccAsked && id == cur?.id) {
            ccAsked = false
            a.snack(if (label != null) "자막: $label" else "이 영상은 자막을 받지 못했어요", "💬")
        }
    }
    private val onError: (String, Throwable) -> Unit = { id, e -> a.runOnUiThread { if (id == cur?.id) showError(e) } }
    private val onRoute: () -> Unit = { a.runOnUiThread { updateRoute() } }

    init {
        root.visibility = View.GONE
        root.setBackgroundColor(Ui.bg)
        root.isClickable = true

        pv.useController = true
        pv.setShowNextButton(true)
        pv.setShowPreviousButton(false)
        pv.setShowFastForwardButton(false)
        pv.setShowRewindButton(false)
        pv.setShowSubtitleButton(false)
        pv.setShowShuffleButton(false)
        pv.setShowVrButton(false)
        pv.controllerShowTimeoutMs = 2500
        pv.setShutterBackgroundColor(Color.BLACK)
        pv.setBackgroundColor(Color.BLACK)
        pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        pv.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        pv.setFullscreenButtonClickListener { toggleFull() }
        pv.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
            setPlayedColor(Ui.RED)
            setScrubberColor(Ui.RED)
            setBufferedColor(0x66FFFFFF)
            setUnplayedColor(0x33FFFFFF)
            // 챕터 나눔 표시
            setAdMarkerColor(0xCCFFFFFF.toInt())
            setPlayedAdMarkerColor(0x99FFFFFF.toInt())
        }
        // 기본 ⚙(속도·트랙)은 숨기고 위 막대 ⚙ 하나로
        pv.findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
        // 자막 모양: 프리텐다드, 반투명 검은 바탕
        pv.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setApplyEmbeddedFontSizes(false)
            setStyle(CaptionStyleCompat(Color.WHITE, 0xB3000000.toInt(), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.TRANSPARENT, Ui.semi(a)))
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.05f)
        }
        buildTopBar()
        pv.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = if (pv.useController && layoutKey != "pip") v else View.GONE
        })

        playerBox.setBackgroundColor(Color.BLACK)
        poster.scaleType = ImageView.ScaleType.CENTER_CROP
        spinner.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        spinner.visibility = View.GONE
        buildError()
        playerBox.addView(pv, Ui.flp(-1, -1))
        playerBox.addView(gestures, Ui.flp(-1, -1))
        playerBox.addView(poster, Ui.flp(-1, -1))
        playerBox.addView(spinner, Ui.flp(Ui.dp(a, 40), Ui.dp(a, 40), Gravity.CENTER))
        playerBox.addView(errorBox, Ui.flp(-1, -1))
        playerBox.addView(topBar, Ui.flp(-1, Ui.dp(a, 52), Gravity.TOP))

        buildInfo()
        buildRelHeader()
    }

    // ── 화면 짜기 ──
    private fun buildTopBar() {
        topBar.visibility = View.GONE
        topBar.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x88000000.toInt(), 0x00000000),
        )
        topBar.setPadding(Ui.dp(a, 4), 0, Ui.dp(a, 4), 0)
        topBar.addView(topDown)
        topBar.addView(topTitle, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 4); marginEnd = Ui.dp(a, 8) })
        val cc = android.widget.FrameLayout(a)
        cc.addView(ccIcon)
        ccBar.background = Ui.rect(Ui.RED, Ui.dp(a, 1).toFloat())
        cc.addView(ccBar, Ui.flp(Ui.dp(a, 20), Ui.dp(a, 2), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Ui.dp(a, 9) })
        topBar.addView(cc)
        topBar.addView(Ui.icon(a, R.drawable.ic_gear, Color.WHITE, desc = "플레이어 설정") { playerMenu() })
        updateCcBtn()
    }

    private fun updateCcBtn() {
        val on = Prefs.cc.isNotEmpty()
        ccIcon.alpha = if (on) 1f else 0.8f
        ccBar.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun updateTop() {
        topTitle.text = if (mode == Mode.FULL) cur?.title ?: "" else ""
        topDown.visibility = if (mode == Mode.EXPANDED || mode == Mode.FULL) View.VISIBLE else View.INVISIBLE
    }

    private fun buildError() {
        errorBox.visibility = View.GONE
        errorBox.setBackgroundColor(Color.BLACK)
        errorBox.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0)
        errorBox.isClickable = true
        errorBox.addView(Ui.emo(a, "😥", 30f))
        errorBox.addView(Ui.tv(a, "${Brand.name} 플레이어로 열지 못했어요", 15f, Color.WHITE, Ui.semi(a)).apply { setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 4)) })
        errorText.gravity = Gravity.CENTER
        errorBox.addView(errorText)
        val row = Ui.lin(a, false, Gravity.CENTER).apply { setPadding(0, Ui.dp(a, 12), 0, 0) }
        row.addView(Ui.pill(a, "🔄", "다시 시도", 0x33FFFFFF, Color.WHITE) { retry() })
        row.addView(Ui.pill(a, "🌐", "웹 플레이어로 보기", Ui.RED, Color.WHITE) { toWeb() }, Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 8) })
        errorBox.addView(row)
    }

    private fun buildInfo() {
        val pad = Ui.dp(a, 14)
        infoCol.setPadding(pad, Ui.dp(a, 12), pad, 0)
        titleTv.setLineSpacing(0f, 1.15f)
        infoCol.addView(titleTv)
        metaTv.setPadding(0, Ui.dp(a, 6), 0, 0)
        infoCol.addView(metaTv)
        val toggleDesc = View.OnClickListener { descTv.visibility = if (descTv.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        titleTv.setOnClickListener(toggleDesc)
        metaTv.setOnClickListener(toggleDesc)

        // 채널 줄
        val chan = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 12)) }
        chanAvatar.scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clipCircle(chanAvatar)
        chan.addView(chanAvatar, Ui.lp(Ui.dp(a, 40), Ui.dp(a, 40)))
        val names = Ui.lin(a)
        names.addView(chanName)
        names.addView(chanSubs.apply { setPadding(0, Ui.dp(a, 3), 0, 0) })
        chan.addView(names, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })
        subBtn.gravity = Gravity.CENTER
        subBtn.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0)
        subBtn.setOnClickListener { toggleSub() }
        chan.addView(subBtn, Ui.lp(-2, Ui.dp(a, 36)))
        chan.setOnClickListener { cur?.channelUrl?.takeIf { it.isNotEmpty() }?.let { a.openChannel(it) } }
        infoCol.addView(chan)

        // 칩
        val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        hs.addView(chips)
        infoCol.addView(hs, Ui.lp(-1, -2))

        // 댓글 (누르면 플레이어 아래 댓글 창)
        infoCol.addView(comments.card, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 12) })
        // 챕터
        chapBox.visibility = View.GONE
        infoCol.addView(chapBox, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 14) })

        // 소리 나가는 곳 (이어폰·차·폰)
        routeBox.background = Ui.rect(Ui.soft, Ui.dp(a, 14).toFloat())
        routeBox.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12))
        routeBox.addView(routeEmoji)
        routeBox.addView(routeText, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 10) })
        routeBox.setOnClickListener { a.openSettings() }
        infoCol.addView(routeBox, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 12) })

        // 설명
        descTv.visibility = View.GONE
        descTv.background = Ui.rect(Ui.soft, Ui.dp(a, 14).toFloat())
        descTv.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12))
        descTv.setLineSpacing(0f, 1.3f)
        descTv.movementMethod = LinkMovementMethod.getInstance()
        descTv.setLinkTextColor(Ui.BLUE)
        infoCol.addView(descTv, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 10) })
    }

    private fun buildRelHeader() {
        relHeader.setPadding(Ui.dp(a, 14), Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 12))
        relHeader.addView(Ui.tv(a, "다음 동영상", 17f, Ui.fg, Ui.titleM(a)), Ui.lp(0, -2, 1f))
        relHeader.addView(Ui.tv(a, "자동재생", 12.5f, Ui.fg2, null))
        autoSw.isChecked = Prefs.autoplay
        Settings.tint(autoSw)
        autoSw.setOnCheckedChangeListener { _, on ->
            Prefs.autoplay = on
            if (on) cur?.let { c -> Hub.ensureNext(c.id, related.firstOrNull()) } else Hub.trimNext()
        }
        relHeader.addView(autoSw)
    }

    private fun renderChips() {
        chips.removeAllViews()
        val gap = Ui.dp(a, 8)
        fun add(v: View) = chips.addView(v, Ui.lp(-2, -2).apply { marginEnd = gap })
        val v = cur
        val liked = v != null && Prefs.isLiked(v.id)
        val likes = (si?.likeCount ?: -1L).let { if (it >= 0) it + (if (liked) 1 else 0) else -1L }
        add(Ui.pill(a, "👍", if (likes >= 0) Fmt.num(likes) else "좋아요", if (liked) Ui.fg else Ui.soft, if (liked) Ui.bg else Ui.fg) { toggleLike() })
        add(Ui.pill(a, "🔗", "공유") { share() })
        val later = v != null && Prefs.isLater(v.id)
        add(Ui.pill(a, if (later) "✅" else "💾", if (later) "저장됨" else "저장") { toggleLater() })
        add(Ui.pill(a, if (audioMode) "🎬" else "🎧", if (audioMode) "영상 보기" else "소리만") { setAudioMode(!audioMode) })
        add(Ui.pill(a, "⏩", speedLabel()) { pickSpeed() })
        add(Ui.pill(a, "💬", if (Prefs.cc.isEmpty()) "자막" else "자막 켬") { pickCaptions() })
        add(Ui.pill(a, "🌐", "웹으로 보기") { toWeb() })
        chips.setPadding(0, 0, Ui.dp(a, 6), 0)
    }

    private fun updateRoute() {
        val (e, _, long) = AudioOut.route()
        routeEmoji.text = e
        routeText.text = long
        a.updateRouteChip()
    }

    /** 화면 모양: 좁게(폰 세로) / 넓게(오토·태블릿 가로) / 전체 */
    fun relayout() {
        val cfg = a.resources.configuration
        val wide = a.isCar || (cfg.screenWidthDp >= 720 && cfg.screenWidthDp > cfg.screenHeightDp)
        val key = when (mode) {
            Mode.FULL -> "full"
            Mode.MINI, Mode.HIDDEN -> "mini"
            else -> if (wide) "wide" else "narrow"
        }
        if (key == layoutKey) return
        layoutKey = key
        root.removeAllViews()
        listOf<View>(playerBox, infoCol, relHeader, relCol).forEach { Ui.detach(it) }
        when (key) {
            "full" -> {
                root.setPadding(0, 0, 0, 0)
                root.setBackgroundColor(Color.BLACK)
                playerBox.setFill(true)
                root.addView(playerBox, Ui.flp(-1, -1))
            }
            "wide" -> {
                root.setPadding(0, insetTop, 0, insetBottom)
                root.setBackgroundColor(Ui.bg)
                playerBox.setFill(false)
                val h = Ui.lin(a, false)
                val left = Ui.lin(a)
                left.addView(playerBox, Ui.lp(-1, -2))
                left.addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(infoCol) }, Ui.lp(-1, 0, 1f))
                h.addView(left, Ui.lp(0, -1, 0.62f))
                val right = Ui.lin(a)
                right.addView(relHeader)
                right.addView(relCol)
                h.addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(right) }, Ui.lp(0, -1, 0.38f))
                root.addView(h, Ui.flp(-1, -1))
            }
            "narrow" -> {
                root.setPadding(0, insetTop, 0, insetBottom)
                root.setBackgroundColor(Ui.bg)
                playerBox.setFill(false)
                val v = Ui.lin(a)
                v.addView(playerBox, Ui.lp(-1, -2))
                val col = Ui.lin(a)
                col.addView(infoCol)
                col.addView(relHeader)
                col.addView(relCol)
                v.addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }, Ui.lp(-1, 0, 1f))
                root.addView(v, Ui.flp(-1, -1))
            }
            else -> {
                root.setPadding(0, 0, 0, 0)
            }
        }
        renderRelated()
        placeComments()
        updateTop()
    }

    /** 댓글 창: 폰 세로는 플레이어 아래 전부, 넓은 화면·전체 화면은 오른쪽 */
    private fun placeComments() {
        val p = comments.panel
        Ui.detach(p)
        if (!comments.isOpen || (mode != Mode.EXPANDED && mode != Mode.FULL) || layoutKey == "pip") return
        val w = if (root.width > 0) root.width else a.resources.displayMetrics.widthPixels
        val lp = if (layoutKey == "narrow") {
            Ui.flp(-1, -1).apply { topMargin = (w * 9) / 16 }
        } else {
            Ui.flp(minOf((w * 0.42f).toInt(), Ui.dp(a, 440)), -1, Gravity.END)
        }
        root.addView(p, lp)
    }

    /** 뒤로 가기: 열린 창(댓글)부터 닫음 */
    fun closePanel(): Boolean {
        if (!comments.isOpen) return false
        comments.close()
        return true
    }

    fun setInsets(top: Int, bottom: Int) {
        insetTop = top
        insetBottom = bottom
        layoutKey = ""
        if (mode == Mode.EXPANDED) relayout()
    }

    // ── 열기 ──
    /** 영상 열기 (웹에서 누른 것·다음 동영상·외부 링크) */
    fun open(id: String, startMs0: Long, hint: Vid?) {
        val pl = Hub.player(a)
        // 지난번에 보다 만 영상은 그 자리부터 (유튜브처럼)
        val resume = if (startMs0 <= 0 && pl.currentMediaItem?.mediaId != id) Prefs.posOf(id) else 0L
        val startMs = if (startMs0 > 0) startMs0 else resume
        val same = pl.currentMediaItem?.mediaId == id && pl.mediaItemCount > 0 && pl.playbackState != Player.STATE_IDLE
        cur = hint ?: Hub.peek()?.currentMediaItem?.takeIf { it.mediaId == id }?.let { Hub.vidOf(it) } ?: Vid(id, "")
        si = null
        related = emptyList()
        if (audioMode) {
            audioMode = false
            Hub.setAudioOnly(false)
        }
        if (comments.isOpen && cur?.id != id) comments.close()
        if (pl.currentMediaItem?.mediaId != id) Hub.loop = false
        expand()
        // 동승자 모드: 바로 전체 화면 (폰을 돌려도 그대로)
        if (passenger && !a.isCar) enterFull(false)
        renderHead()
        errorBox.visibility = View.GONE
        if (same) {
            poster.visibility = if (pl.videoSize.width > 0) View.GONE else View.VISIBLE
            if (startMs > 0) pl.seekTo(startMs)
            pl.play()
        } else {
            pl.pause()
            poster.visibility = View.VISIBLE
            spinner.visibility = View.VISIBLE
        }
        Img.load(poster, cur?.thumb?.ifEmpty { null } ?: Yt.thumb(id), 1280)
        if (resume > 0) a.snack("지난번 본 ${Fmt.dur(resume / 1000)}부터 이어서 재생해요", "⏯️")
        val t = ++token
        Yt.io.execute {
            val r = runCatching { Yt.info(id) }
            a.runOnUiThread {
                if (t != token) return@runOnUiThread
                // 댓글은 재생 정보를 받은 뒤에 (영상 시작을 늦추지 않게)
                comments.load(id)
                r.onSuccess { i ->
                    bind(i)
                    if (!same) Hub.play(a, Yt.vid(i), if (Prefs.autoplay) related else emptyList(), startMs)
                    else Hub.ensureNext(id, related.firstOrNull())
                }.onFailure { e ->
                    spinner.visibility = View.GONE
                    showError(e)
                }
            }
        }
    }

    /** 플레이어가 다음 영상으로 넘어가면 화면도 따라감 (자동재생) */
    private fun follow(v: Vid) {
        cur = v
        si = null
        related = emptyList()
        renderHead()
        // 자동재생: 새 영상 첫 화면이 이미 그려졌으면(넘어감 알림보다 먼저 올 수 있음) 썸네일로 덮지 않음
        poster.visibility = if (audioMode || Hub.framedId != v.id) View.VISIBLE else View.GONE
        Img.load(poster, v.thumb.ifEmpty { Yt.thumb(v.id) }, 1280)
        val t = ++token
        Yt.io.execute {
            val r = runCatching { Yt.info(v.id) }
            a.runOnUiThread {
                if (t != token) return@runOnUiThread
                if (mode != Mode.HIDDEN) comments.load(v.id)
                r.onSuccess { i ->
                    bind(i)
                    Hub.ensureNext(v.id, related.firstOrNull())
                }
            }
        }
    }

    /** 앱을 열었을 때 이미 재생 중인 영상(오토에서 고른 것 등)에 맞춤 */
    fun syncFromPlayer(expandNow: Boolean) {
        val m = Hub.peek()?.currentMediaItem ?: return
        if (cur?.id != m.mediaId) {
            if (expandNow) open(m.mediaId, 0, Hub.vidOf(m)) else follow(Hub.vidOf(m))
        } else if (expandNow) {
            expand()
        }
        if (mode == Mode.HIDDEN) {
            mode = Mode.MINI
            a.showMini(true)
        }
    }

    private fun renderHead() {
        val v = cur ?: return
        titleTv.text = v.title.ifEmpty { "불러오는 중…" }
        metaTv.text = Fmt.meta(v, false)
        chanName.text = v.channel
        chanSubs.text = ""
        Img.load(chanAvatar, v.avatar.ifEmpty { null }, 120)
        updateSubBtn()
        renderChips()
        updateRoute()
        descTv.text = ""
        descTv.visibility = View.GONE
        chapters = emptyList()
        renderChapters()
        updateTop()
        relCol.removeAllViews()
        relCol.addView(Ui.tv(a, "다음 동영상을 찾는 중이에요", 13f, Ui.fg3, null).apply { setPadding(Ui.dp(a, 14), Ui.dp(a, 8), 0, Ui.dp(a, 30)) })
    }

    private fun bind(i: StreamInfo) {
        si = i
        val v = Yt.vid(i)
        cur = v
        related = Yt.related(i)
        titleTv.text = v.title
        metaTv.text = listOf(Fmt.views(v.views), v.date, "더보기").filter { it.isNotEmpty() }.joinToString("  ·  ")
        chanName.text = v.channel
        chanSubs.text = Fmt.subs(i.uploaderSubscriberCount)
        Img.load(chanAvatar, v.avatar.ifEmpty { null }, 120)
        updateSubBtn()
        renderChips()
        descTv.text = Links.of(i.description, { onLink(it) }, { seekTo(it) })
        chapters = i.streamSegments.orEmpty().sortedBy { it.startTimeSeconds }
        renderChapters()
        updateTop()
        renderRelated()
    }

    private fun renderRelated() {
        relCol.removeAllViews()
        if (related.isEmpty()) return
        val wide = layoutKey == "wide"
        related.take(30).forEach { v ->
            relCol.addView(if (wide) Rows.compact(a, v) { open(it.id, 0, it) } else Rows.big(a, v) { open(it.id, 0, it) })
        }
        relCol.addView(View(a), Ui.lp(-1, Ui.dp(a, 24)))
    }

    private fun updateSubBtn() {
        val url = cur?.channelUrl ?: ""
        val on = Prefs.isSub(url)
        subBtn.text = if (on) "구독중" else "구독"
        subBtn.setTextColor(if (on) Ui.fg else Ui.bg)
        Ui.press(subBtn, Ui.rect(if (on) Ui.soft else Ui.fg, Ui.dp(a, 18).toFloat()), Ui.dp(a, 18).toFloat())
        subBtn.visibility = if (url.isEmpty()) View.GONE else View.VISIBLE
    }

    fun refreshSub() = updateSubBtn()

    private fun toggleSub() {
        val v = cur ?: return
        if (v.channelUrl.isEmpty()) return
        val on = Prefs.toggleSub(Chan(v.channelUrl, v.channel, v.avatar))
        Yt.clearFeed()
        updateSubBtn()
        if (on) a.onSubscribed() else NewVideos.schedule(a)
        a.snack(if (on) "구독했어요. [구독] 탭에 새 영상이 모여요" else "구독을 취소했어요", if (on) "🔔" else "👋")
    }

    // ── 동작 ──
    private fun setAudioMode(on: Boolean) {
        audioMode = on
        val pl = Hub.peek() ?: return
        Hub.setAudioOnly(on)
        if (!on) Hub.upgradeToVideo()
        poster.visibility = if (on) View.VISIBLE else poster.visibility
        if (!on && pl.videoSize.width > 0) poster.visibility = View.GONE
        renderChips()
        a.snack(if (on) "소리만 받아요. 데이터를 아껴요" else "영상도 다시 보여 드려요", if (on) "🎧" else "🎬")
    }

    private fun speedText(d: Double): String = (if (d == Math.floor(d)) d.toInt().toString() else d.toString()) + "배속"

    private fun speedLabel(): String = speedText((Hub.peek()?.playbackParameters?.speed ?: 1f).toDouble().let { Math.round(it * 100) / 100.0 })

    private fun pickSpeed() {
        val now = (Hub.peek()?.playbackParameters?.speed ?: 1f).toDouble()
        Sheet.pick(a, "재생 속도", SPEEDS.map { if (it == 1.0) "보통 (1배속)" else speedText(it) }, SPEEDS.indexOfFirst { Math.abs(it - now) < 0.01 }) { n ->
            Hub.peek()?.setPlaybackSpeed(SPEEDS[n].toFloat())
            renderChips()
        }
    }

    // ── ⚙ 플레이어 메뉴 (유튜브처럼) ──
    private fun playerMenu() {
        Sheet.open(a, null) { col, d ->
            Sheet.row(a, col, "📺", "화질", qualityLabel()) { d.dismiss(); pickQuality() }
            Sheet.row(a, col, "💬", "자막", Captions.label(Prefs.cc)) { d.dismiss(); pickCaptions() }
            Sheet.row(a, col, "⏩", "재생 속도", speedLabel()) { d.dismiss(); pickSpeed() }
            Sheet.row(a, col, "🔁", "동영상 반복", if (Hub.loop) "켬" else "끔") {
                d.dismiss()
                Hub.loop = !Hub.loop
                a.snack(if (Hub.loop) "이 영상을 반복해요" else "반복을 껐어요", "🔁")
            }
            Sheet.row(a, col, "🌙", "잠자기 타이머", sleepLabel()) { d.dismiss(); pickSleep() }
            Sheet.row(a, col, if (audioMode) "🎬" else "🎧", "소리만 듣기", if (audioMode) "켬" else "끔") { d.dismiss(); setAudioMode(!audioMode) }
        }
    }

    private fun heights(): List<Int> =
        si?.videoOnlyStreams.orEmpty().map { Yt.height(it) }.filter { it in 1..4320 }.distinct().sortedDescending()

    private fun qualityLabel(): String {
        if (Hub.manualHeight > 0) return "${Hub.manualHeight}p"
        val h = Hub.peek()?.videoFormat?.height ?: 0
        return if (h > 0) "자동 (${h}p)" else "자동"
    }

    private fun pickQuality() {
        val hs = heights()
        if (hs.isEmpty()) {
            a.snack("영상 정보를 불러온 뒤에 고를 수 있어요", "📺")
            return
        }
        val labels = listOf("자동 (추천)") + hs.map { "${it}p" + if (it >= 720) " HD" else "" }
        val sel = if (Hub.manualHeight <= 0) 0 else hs.indexOf(Hub.manualHeight) + 1
        Sheet.pick(a, "화질", labels, sel) { n ->
            Hub.manualHeight = if (n == 0) 0 else hs[n - 1]
            Hub.reload()
            a.snack(if (n == 0) "화질: 자동 (화면·데이터에 맞춰요)" else "화질: ${hs[n - 1]}p", "📺")
        }
    }

    /** 위 막대 CC: 켜고 끄기 (마지막에 고른 언어, 처음엔 한국어 우선) */
    private fun toggleCc() {
        if (Prefs.cc.isEmpty()) {
            val i = si
            if (i != null && i.subtitles.isNullOrEmpty()) {
                a.snack("이 영상은 자막이 없어요", "💬")
                return
            }
            Prefs.cc = Prefs.ccLast
            Hub.applyText()
            if (Hub.hasText()) a.snack("자막을 켰어요", "💬")
            else {
                ccAsked = true
                Hub.reload()
            }
        } else {
            Prefs.cc = ""
            Hub.applyText()
            a.snack("자막을 껐어요", "💬")
        }
        updateCcBtn()
        renderChips()
    }

    private fun pickCaptions() {
        val i = si
        if (i == null) {
            a.snack("영상 정보를 불러온 뒤에 고를 수 있어요", "💬")
            return
        }
        val opts = Captions.options(i)
        if (opts.isEmpty()) {
            a.snack("이 영상은 자막이 없어요", "💬")
            return
        }
        val keys = listOf("", "ko") + opts.map { it.key }
        val labels = listOf("끔", "자동 (한국어 우선)") + opts.map { it.label }
        Sheet.pick(a, "자막", labels, keys.indexOf(Prefs.cc).coerceAtLeast(0)) { n ->
            val k = keys[n]
            Prefs.cc = k
            Hub.applyText()
            if (k.isNotEmpty()) {
                ccAsked = true
                Hub.reload()
            } else {
                a.snack("자막을 껐어요", "💬")
            }
            updateCcBtn()
            renderChips()
        }
    }

    private fun sleepLabel(): String = when {
        Hub.sleepAtEnd -> "이 영상 끝나면"
        Hub.sleepAt > 0 -> "${((Hub.sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)}분 남음"
        else -> "끔"
    }

    private fun pickSleep() {
        val mins = listOf(0, 10, 15, 20, 30, 45, 60, 90, -1)
        val labels = mins.map { if (it == 0) "끔" else if (it == -1) "이 영상 끝나면" else "${it}분" }
        val sel = if (Hub.sleepAtEnd) mins.size - 1 else if (Hub.sleepAt > 0) -1 else 0
        Sheet.pick(a, "잠자기 타이머", labels, sel) { n ->
            Hub.setSleep(mins[n])
            a.snack(
                when {
                    mins[n] == 0 -> "잠자기 타이머를 껐어요"
                    mins[n] == -1 -> "이 영상이 끝나면 멈춰요"
                    else -> "${mins[n]}분 뒤에 멈춰요"
                },
                "🌙",
            )
        }
    }

    // ── 좋아요·저장 (로그인 없이 이 폰에) ──
    private fun toggleLike() {
        val v = cur ?: return
        if (v.title.isEmpty()) return
        val on = Prefs.toggleLike(v)
        renderChips()
        a.snack(if (on) "좋아요 표시한 동영상에 넣었어요 (내 페이지)" else "좋아요를 취소했어요", if (on) "👍" else "👋")
    }

    private fun toggleLater() {
        val v = cur ?: return
        if (v.title.isEmpty()) return
        val on = Prefs.toggleLater(v)
        renderChips()
        a.snack(if (on) "나중에 볼 동영상에 저장했어요 (내 페이지)" else "저장을 취소했어요", if (on) "💾" else "👋")
    }

    // ── 챕터 ──
    private fun renderChapters() {
        chapBox.removeAllViews()
        val pl = pv
        val marks = chapters.map { it.startTimeSeconds * 1000L }.filter { it > 0 }
        if (marks.isEmpty()) pl.setExtraAdGroupMarkers(null, null) else pl.setExtraAdGroupMarkers(marks.toLongArray(), BooleanArray(marks.size))
        if (chapters.size < 2) {
            chapBox.visibility = View.GONE
            return
        }
        chapBox.visibility = View.VISIBLE
        val head = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
        head.addView(Ui.emo(a, "📑", 15f))
        head.addView(Ui.tv(a, "챕터 ${chapters.size}개", 14.5f, Ui.fg, Ui.semi(a)), Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 6) })
        chapBox.addView(head)
        val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val row = Ui.lin(a, false)
        val thumbFallback = cur?.thumb?.ifEmpty { null } ?: cur?.let { Yt.thumb(it.id) }
        chapters.forEach { seg ->
            val c = Ui.lin(a)
            val box = FrameLayout(a)
            val img = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            Ui.clip(img, Ui.dp(a, 10).toFloat())
            box.addView(img, Ui.flp(-1, -1))
            Img.load(img, seg.previewUrl?.ifEmpty { null } ?: thumbFallback, 320)
            val t = Ui.tv(a, Fmt.dur(seg.startTimeSeconds.toLong()).ifEmpty { "0:00" }, 11.5f, Color.WHITE, Ui.semi(a)).apply {
                background = Ui.rect(0xCC000000.toInt(), Ui.dp(a, 4).toFloat())
                setPadding(Ui.dp(a, 5), Ui.dp(a, 2), Ui.dp(a, 5), Ui.dp(a, 2))
            }
            box.addView(t, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(Ui.dp(a, 6), 0, 0, Ui.dp(a, 6)) })
            c.addView(box, Ui.lp(Ui.dp(a, 150), Ui.dp(a, 84)))
            c.addView(Ui.tv(a, seg.title ?: "", 13f, Ui.fg, Ui.semi(a), 2).apply { setPadding(0, Ui.dp(a, 6), 0, 0) }, Ui.lp(Ui.dp(a, 150), -2))
            Ui.press(c, null, Ui.dp(a, 10).toFloat())
            c.setOnClickListener { seekTo(seg.startTimeSeconds * 1000L) }
            row.addView(c, Ui.lp(-2, -2).apply { marginEnd = Ui.dp(a, 10) })
        }
        hs.addView(row)
        chapBox.addView(hs, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 8) })
    }

    /** 공유: 링크 · 지금 시간부터 · 링크 복사 (유튜브 공유처럼) */
    private fun share() {
        val v = cur ?: return
        val pos = Hub.peek()?.takeIf { it.currentMediaItem?.mediaId == v.id }?.currentPosition ?: 0L
        val link = "https://youtu.be/${v.id}"
        fun send(u: String) {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, v.title)
                .putExtra(Intent.EXTRA_TEXT, "${v.title}\n$u")
            a.startActivity(Intent.createChooser(i, "공유"))
        }
        Sheet.open(a, "공유") { col, d ->
            Sheet.row(a, col, "🔗", "링크 공유", "youtu.be") { d.dismiss(); send(link) }
            if (pos >= 1000) Sheet.row(a, col, "⏱️", "지금 시간부터 공유", Fmt.dur(pos / 1000)) { d.dismiss(); send("$link?t=${pos / 1000}") }
            Sheet.row(a, col, "📋", "링크 복사", "") {
                d.dismiss()
                a.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(v.title, link))
                a.snack("링크를 복사했어요", "📋")
            }
        }
    }

    /** 설명·댓글 속 링크: 같은 영상 시간이면 그 자리로, 다른 영상·채널은 깃튜브에서, 나머지는 브라우저 */
    private fun onLink(url: String) {
        val u = android.net.Uri.parse(url)
        val id = Yt.idOf(url)
        val t = Links.timeOf(u.getQueryParameter("t") ?: u.getQueryParameter("start"))
        when {
            id != null && id == cur?.id -> seekTo(t ?: 0L)
            id != null -> open(id, t ?: 0L, null)
            Yt.isChannelUrl(url) -> a.openChannel(url)
            u.path?.startsWith("/hashtag/") == true || u.path == "/results" -> a.openExternal(u)
            else -> a.openExternal(u)
        }
    }

    /** 그 시간으로 (설명·댓글 속 1:23, 챕터) */
    fun seekTo(ms: Long) {
        val pl = Hub.peek() ?: return
        if (pl.currentMediaItem?.mediaId != cur?.id) return
        pl.seekTo(ms)
        pl.play()
        a.snack("${Fmt.dur(ms / 1000).ifEmpty { "0:00" }}부터 재생해요", "⏱️")
    }

    private fun retry() {
        val v = cur ?: return
        Yt.forget(v.id)
        open(v.id, 0, v)
    }

    /** 깃튜브 플레이어 대신 유튜브 웹 플레이어로 (이어폰 우선·오토는 안 됨) */
    private fun toWeb() {
        val v = cur ?: return
        val pos = Hub.peek()?.currentPosition ?: 0L
        Hub.stop()
        hide()
        a.openInWeb(v.id, pos)
    }

    private fun showError(e: Throwable) {
        errorBox.visibility = View.VISIBLE
        spinner.visibility = View.GONE
        val raw = (e.cause?.message ?: "") + " " + (e.message ?: "") + " " + e.javaClass.simpleName
        errorText.text = when {
            raw.contains("bot", true) || raw.contains("SignInConfirm") -> "유튜브가 이 인터넷 연결을 잠시 막았어요.\n웹 플레이어로 보거나 조금 뒤에 다시 시도해 주세요."
            raw.contains("AgeRestricted") -> "나이 확인이 필요한 영상이라 웹 플레이어로 봐야 해요"
            raw.contains("Private") -> "비공개 영상이에요"
            raw.contains("Paid") || raw.contains("Premium") -> "유료(프리미엄) 영상이라 열 수 없어요"
            raw.contains("Geographic") || raw.contains("country", true) -> "이 나라에서는 볼 수 없는 영상이에요"
            e is PlaybackException -> "재생 중 문제가 생겼어요 · ${e.errorCodeName}"
            else -> "유튜브가 재생 정보를 주지 않았어요 · ${(e.message ?: e.javaClass.simpleName).take(60)}"
        }
        if (si == null) {
            titleTv.text = cur?.title?.ifEmpty { null } ?: "영상 정보를 못 불러왔어요"
            relCol.removeAllViews()
        }
    }

    // ── 펼치기·접기·전체 화면 ──
    fun expand() {
        if (mode == Mode.EXPANDED) return
        val wasMini = mode == Mode.MINI
        mode = Mode.EXPANDED
        Ui.detach(pv)
        playerBox.addView(pv, 0, Ui.flp(-1, -1))
        pv.useController = true
        gestures.visibility = View.VISIBLE
        root.visibility = View.VISIBLE
        layoutKey = ""
        relayout()
        a.showMini(false)
        a.onWatchShown(true)
        if (!wasMini) {
            root.translationY = Ui.dp(a, 60).toFloat()
            root.alpha = 0f
            root.animate().translationY(0f).alpha(1f).setDuration(180).start()
        }
        Hub.upgradeToVideo()
    }

    fun collapse() {
        comments.close()
        if (mode == Mode.FULL) exitFull()
        mode = Mode.MINI
        root.visibility = View.GONE
        layoutKey = ""
        gestures.resetBrightness()
        Ui.detach(pv)
        pv.useController = false
        a.miniVideo.addView(pv, 0, Ui.flp(-1, -1))
        a.showMini(true)
        a.onWatchShown(false)
    }

    fun hide() {
        comments.close()
        if (mode == Mode.FULL) exitFull()
        mode = Mode.HIDDEN
        root.visibility = View.GONE
        layoutKey = ""
        gestures.resetBrightness()
        a.showMini(false)
        a.onWatchShown(false)
        token++
    }

    fun close() {
        Hub.stop()
        hide()
        cur = null
    }

    private fun toggleFull() {
        if (mode == Mode.FULL) exitFull() else enterFull(false)
    }

    fun enterFull(byRotate: Boolean) {
        if (mode != Mode.EXPANDED) return
        mode = Mode.FULL
        fullByRotate = byRotate
        relayout()
        a.immersive(true)
        if (!byRotate && !a.isCar) a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun exitFull() {
        if (mode != Mode.FULL) return
        mode = Mode.EXPANDED
        pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        a.immersive(false)
        if (!fullByRotate && !a.isCar) a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        fullByRotate = false
        layoutKey = ""
        relayout()
    }

    /** 폰을 눕히면 전체 화면, 세우면 원래대로 (유튜브 앱처럼) */
    fun onConfig() {
        val cfg = a.resources.configuration
        val phone = !a.isCar && cfg.smallestScreenWidthDp < 600
        val land = cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (phone && land && mode == Mode.EXPANDED) enterFull(true)
        else if (phone && !land && mode == Mode.FULL && fullByRotate) exitFull()
        else if (mode == Mode.EXPANDED) relayout()
    }

    /** 작은 화면(PIP): 플레이어만 */
    fun pip(on: Boolean) {
        if (on) comments.close()
        if (on) topBar.visibility = View.GONE
        pv.useController = !on
        gestures.visibility = if (on) View.GONE else View.VISIBLE
        if (on) {
            layoutKey = ""
            val prev = mode
            mode = Mode.FULL
            relayout()
            mode = prev
            layoutKey = "pip"
        } else {
            layoutKey = ""
            relayout()
        }
    }

    // ── 플레이어 붙이기 ──
    fun attach() {
        val pl = Hub.player(a)
        pl.removeListener(listener)
        pl.addListener(listener)
        pv.player = pl
        if (!Hub.errorListeners.contains(onError)) Hub.errorListeners.add(onError)
        if (!Hub.frameListeners.contains(onFrame)) Hub.frameListeners.add(onFrame)
        Hub.subNotice = onSub
        updateCcBtn()
        if (!AudioOut.listeners.contains(onRoute)) AudioOut.listeners.add(onRoute)
        updateRoute()
    }

    /** 다른 화면(오토)이 가져갔던 영상을 다시 이 화면으로 */
    fun reattach() {
        pv.player = null
        attach()
    }

    /** 동승자 모드: 가운데 재생 버튼을 크게 */
    var passenger = false
        private set

    fun setPassenger(on: Boolean) {
        passenger = on
        val id = a.resources.getIdentifier("exo_center_controls", "id", a.packageName)
        if (id != 0) pv.findViewById<View>(id)?.let {
            val s = if (on) 1.4f else 1f
            it.scaleX = s
            it.scaleY = s
        }
    }

    fun detach() {
        pv.player = null
        Hub.peek()?.removeListener(listener)
        Hub.errorListeners.remove(onError)
        Hub.frameListeners.remove(onFrame)
        AudioOut.listeners.remove(onRoute)
    }

    fun isPlaying() = Hub.peek()?.isPlaying == true

    companion object {
        private val SPEEDS = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)
    }
}

/** Ratio를 꽉 채우기로 바꾸는 도우미 (전체 화면) */
private fun Ratio.setFill(fill: Boolean) {
    this.fill = fill
    requestLayout()
}
