package com.featherx.tube

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 영상 목록 한 줄 — 유튜브 앱 모양 + 우리 글꼴 */
object Rows {
    private fun badge(a: MainActivity, v: Vid): TextView? {
        val live = v.live
        val t = if (live) "실시간" else Fmt.dur(v.duration)
        if (t.isEmpty()) return null
        return Ui.tv(a, t, 11.5f, Color.WHITE, Ui.semi(a)).apply {
            background = Ui.rect(if (live) Ui.RED else 0xCC000000.toInt(), Ui.dp(a, 4).toFloat())
            setPadding(Ui.dp(a, 5), Ui.dp(a, 2), Ui.dp(a, 5), Ui.dp(a, 2))
        }
    }

    fun avatar(a: MainActivity, url: String, name: String, size: Int): View {
        if (url.isNotEmpty()) {
            return ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                Ui.clipCircle(this)
                Img.load(this, url, size * 3)
            }
        }
        return Ui.tv(a, name.take(1).ifEmpty { "?" }, size / 2.6f, Ui.fg2, Ui.semi(a)).apply {
            gravity = Gravity.CENTER
            background = Ui.oval(Ui.soft)
        }
    }

    private fun thumb(a: MainActivity, v: Vid, radius: Int, maxW: Int): FrameLayout {
        val box = Ratio(a)
        Ui.clip(box, Ui.dp(a, radius).toFloat())
        val img = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(img, Ui.flp(-1, -1))
        badge(a, v)?.let { box.addView(it, Ui.flp(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, Ui.dp(a, 6), Ui.dp(a, 6)) }) }
        // 보다 만 영상: 아래 빨간 막대 (유튜브처럼)
        val f = Prefs.progressOf(v.id)
        if (f > 0.01f) {
            val bar = Ui.lin(a, false).apply { setBackgroundColor(0x66FFFFFF) }
            bar.addView(View(a).apply { setBackgroundColor(Ui.RED) }, Ui.lp(0, -1, f))
            bar.addView(View(a), Ui.lp(0, -1, 1f - f))
            box.addView(bar, Ui.flp(-1, Ui.dp(a, 3), Gravity.BOTTOM))
        }
        Img.load(img, v.thumb.ifEmpty { Yt.thumb(v.id) }, maxW)
        return box
    }

    /** 큰 썸네일 (홈·구독·다음 동영상 세로 화면) */
    fun big(a: MainActivity, v: Vid, isNew: Boolean = false, open: (Vid) -> Unit): View {
        val box = Ui.lin(a).apply { setPadding(0, 0, 0, Ui.dp(a, 18)) }
        val th = thumb(a, v, 12, 720)
        if (isNew) th.addView(Ui.tv(a, "새 영상", 11.5f, Color.WHITE, Ui.semi(a)).apply {
            background = Ui.rect(Ui.RED, Ui.dp(a, 4).toFloat())
            setPadding(Ui.dp(a, 6), Ui.dp(a, 2), Ui.dp(a, 6), Ui.dp(a, 2))
        }, Ui.flp(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(Ui.dp(a, 8), Ui.dp(a, 8), 0, 0) })
        box.addView(th, Ui.lp(-1, -2).apply { setMargins(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0) })
        val row = Ui.lin(a, false).apply { setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), 0) }
        row.addView(avatar(a, v.avatar, v.channel, 36), Ui.lp(Ui.dp(a, 36), Ui.dp(a, 36)))
        val txt = Ui.lin(a)
        txt.addView(Ui.tv(a, v.title, 15f, Ui.fg, Ui.semi(a), 2).apply { setLineSpacing(0f, 1.15f) })
        txt.addView(Ui.tv(a, Fmt.meta(v), 12.5f, Ui.fg2, null, 2).apply { setPadding(0, Ui.dp(a, 4), 0, 0) })
        row.addView(txt, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })
        box.addView(row)
        Ui.press(box, null, 0f)
        box.setOnClickListener { open(v) }
        box.setOnLongClickListener { a.videoMenu(v); true }
        return box
    }

    /** 왼쪽 썸네일 + 오른쪽 글 (넓은 화면의 다음 동영상) */
    fun compact(a: MainActivity, v: Vid, open: (Vid) -> Unit): View {
        val row = Ui.lin(a, false).apply { setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6)) }
        row.addView(thumb(a, v, 8, 360), Ui.lp(Ui.dp(a, 160), Ui.dp(a, 90)))
        val txt = Ui.lin(a)
        txt.addView(Ui.tv(a, v.title, 13.5f, Ui.fg, Ui.semi(a), 2).apply { setLineSpacing(0f, 1.12f) })
        txt.addView(Ui.tv(a, v.channel, 11.5f, Ui.fg2, null, 1).apply { setPadding(0, Ui.dp(a, 4), 0, 0) })
        txt.addView(Ui.tv(a, Fmt.meta(v, false), 11.5f, Ui.fg2, null, 1))
        row.addView(txt, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 10) })
        Ui.press(row, null, 0f)
        row.setOnClickListener { open(v) }
        row.setOnLongClickListener { a.videoMenu(v); true }
        return row
    }

    /** 가로로 넘기는 작은 카드 (내 페이지 기록) */
    fun card(a: MainActivity, v: Vid, open: (Vid) -> Unit): View {
        val box = Ui.lin(a)
        box.addView(thumb(a, v, 10, 360), Ui.lp(Ui.dp(a, 168), Ui.dp(a, 94)))
        box.addView(Ui.tv(a, v.title, 13f, Ui.fg, Ui.semi(a), 2).apply { setPadding(0, Ui.dp(a, 8), 0, 0); setLineSpacing(0f, 1.1f) }, Ui.lp(Ui.dp(a, 168), -2))
        box.addView(Ui.tv(a, v.channel, 11.5f, Ui.fg2, null, 1).apply { setPadding(0, Ui.dp(a, 3), 0, 0) }, Ui.lp(Ui.dp(a, 168), -2))
        Ui.press(box, null, Ui.dp(a, 10).toFloat())
        box.setOnClickListener { open(v) }
        box.setOnLongClickListener { a.videoMenu(v); true }
        return box
    }

    /** 비었을 때·불러올 때 (토스페이스 그림 + 말) */
    fun state(a: MainActivity, emoji: String, title: String, sub: String): View {
        val box = Ui.lin(a, true, Gravity.CENTER).apply { setPadding(Ui.dp(a, 24), Ui.dp(a, 60), Ui.dp(a, 24), Ui.dp(a, 60)) }
        box.addView(Ui.emo(a, emoji, 44f))
        box.addView(Ui.tv(a, title, 17f, Ui.fg, Ui.titleM(a)).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 6)) })
        box.addView(Ui.tv(a, sub, 13.5f, Ui.fg2, null).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f) })
        return box
    }

    fun header(a: MainActivity, title: String, right: View? = null): LinearLayout {
        val row = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 10)) }
        row.addView(Ui.tv(a, title, 22f, Ui.fg, Ui.title(a)), Ui.lp(0, -2, 1f))
        right?.let { row.addView(it) }
        return row
    }

    fun section(a: MainActivity, emoji: String, title: String, right: View? = null): LinearLayout {
        val row = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 22), Ui.dp(a, 12), Ui.dp(a, 10)) }
        row.addView(Ui.emo(a, emoji, 17f))
        row.addView(Ui.tv(a, title, 17f, Ui.fg, Ui.titleM(a)), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 8) })
        right?.let { row.addView(it) }
        return row
    }

    fun textBtn(a: MainActivity, label: String, color: Int = Ui.BLUE, onClick: (View) -> Unit): TextView =
        Ui.tv(a, label, 13.5f, color, Ui.semi(a)).apply {
            setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8))
            Ui.press(this, null, Ui.dp(a, 8).toFloat())
            setOnClickListener(onClick)
        }
}

/** [구독] 탭 — 로그인 없이 이 폰에 구독한 채널들의 새 영상 */
class SubsPage(private val a: MainActivity) {
    val view = FrameLayout(a)
    private val scroll = ScrollView(a)
    private val col = Ui.lin(a)
    private var loading = false
    /** true: 새 영상만 / false: 전체 최근 영상 */
    private var onlyNew = true
    private var userPicked = false

    /** 알림·홈에서 '새 영상'으로 바로 */
    fun showNew() {
        onlyNew = true
        userPicked = true
        show()
    }

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(col)
        view.addView(scroll, Ui.flp(-1, -1))
    }

    /** 지금 보여 주는 목록 (같은 목록이면 다시 그리지 않음 → 돌아와도 보던 자리 그대로) */
    private var shown: List<Vid>? = null
    private var shownNew = true
    private var shownMark = ""

    /** 본 영상·구독·[모두 봤어요]가 바뀌면 다시 그림 (새 영상 표시가 맞게) */
    private fun mark() = "${Prefs.history().firstOrNull()?.id}/${Prefs.subs().size}/${Prefs.newClearedAt}"

    fun show() {
        // 15분 안에 받은 것 → 그대로 / 그보다 오래된 것 → 일단 보여 주고 새로 받음
        val ready = Yt.feedCached()
        val stale = ready ?: Yt.feedStale()
        if (stale == null || stale !== shown || shownNew != onlyNew || shownMark != mark() || col.childCount == 0) render(stale, stale == null)
        if (ready == null) refresh(false)
    }

    fun refresh(fresh: Boolean) {
        if (loading) return
        val subs = Prefs.subs()
        if (subs.isEmpty()) {
            render(emptyList(), false)
            return
        }
        loading = true
        if (fresh) render(Yt.feedStale(), true)
        Yt.io.execute {
            val l = try { Yt.feed(subs, fresh) } catch (_: Throwable) { null }
            a.runOnUiThread {
                loading = false
                // 오래된 목록을 내려 보는 중이면 갑자기 바꾸지 않음 (다음에 열 때 새 목록)
                if (!fresh && l != null && shown != null && scroll.scrollY > Ui.dp(a, 40)) return@runOnUiThread
                if (l == null && shown != null && !fresh) return@runOnUiThread
                render(l ?: shown, false, l == null)
            }
        }
    }

    private fun render(list: List<Vid>?, busy: Boolean, failed: Boolean = false) {
        shown = list
        shownNew = onlyNew
        shownMark = mark()
        col.removeAllViews()
        col.addView(Rows.header(a, "구독", Ui.icon(a, R.drawable.ic_refresh, Ui.fg, desc = "새로 고침") { refresh(true) }))
        val subs = Prefs.subs()
        if (subs.isNotEmpty()) {
            val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
            val row = Ui.lin(a, false).apply { setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 10), Ui.dp(a, 12)) }
            Fill.list(row, subs, 8, 6) { c ->
                val item = Ui.lin(a, true, Gravity.CENTER_HORIZONTAL).apply { setPadding(Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4)) }
                item.addView(Rows.avatar(a, c.avatar, c.name, 56), Ui.lp(Ui.dp(a, 56), Ui.dp(a, 56)))
                item.addView(Ui.tv(a, c.name, 11.5f, Ui.fg2, null, 1).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(a, 6), 0, 0) }, Ui.lp(Ui.dp(a, 68), -2))
                Ui.press(item, null, Ui.dp(a, 12).toFloat())
                item.setOnClickListener { a.openChannel(c.url) }
                item
            }
            hs.addView(row)
            col.addView(hs)
            col.addView(View(a).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
            col.addView(View(a), Ui.lp(-1, Ui.dp(a, 12)))
        }
        when {
            subs.isEmpty() -> {
                col.addView(Rows.state(a, "📭", "구독한 채널이 없어요", "영상 화면·채널 화면의 [구독]을 누르거나\n영상을 길게 눌러 구독하면 여기에 모여요.\n로그인 없이 이 폰에만 저장해요."))
                col.addView(Ui.pill(a, "📥", "유튜브 구독 목록 가져오기") { a.importGuide() }, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            }
            list == null && busy -> col.addView(Rows.state(a, "⏳", "새 영상을 모으는 중이에요", "채널 ${subs.size}곳을 둘러보고 있어요"))
            failed -> col.addView(Rows.state(a, "📡", "새 영상을 못 가져왔어요", "인터넷 연결을 확인하고 위 새로 고침을 눌러 주세요"))
            list.isNullOrEmpty() -> col.addView(Rows.state(a, "🌱", "아직 올라온 영상이 없어요", "조금 뒤에 다시 와 주세요"))
            else -> renderList(list ?: emptyList())
        }
        shownNew = onlyNew
        a.updateSubsBadge()
    }

    private fun renderList(list: List<Vid>) {
        val fresh = NewVideos.of(list)
        if (!userPicked) onlyNew = fresh.isNotEmpty()
        // 칩: 새 영상 N / 전체
        val chips = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), Ui.dp(a, 12)) }
        fun chip(label: String, on: Boolean, click: () -> Unit) {
            chips.addView(Ui.tv(a, label, 14f, if (on) Ui.bg else Ui.fg, Ui.semi(a)).apply {
                gravity = Gravity.CENTER
                setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0)
                Ui.press(this, Ui.rect(if (on) Ui.fg else Ui.soft, Ui.dp(a, 10).toFloat()), Ui.dp(a, 10).toFloat())
                setOnClickListener { click() }
            }, Ui.lp(-2, Ui.dp(a, 34)).apply { marginEnd = Ui.dp(a, 8) })
        }
        chip(if (fresh.isEmpty()) "🆕 새 영상" else "🆕 새 영상 ${fresh.size}", onlyNew) { onlyNew = true; userPicked = true; render(list, false) }
        chip("전체 최근 영상", !onlyNew) { onlyNew = false; userPicked = true; render(list, false) }
        chips.addView(View(a), Ui.lp(0, 1, 1f))
        if (onlyNew && fresh.isNotEmpty()) chips.addView(Rows.textBtn(a, "모두 봤어요") {
            NewVideos.markAllSeen()
            NewVideos.clearNotification(a)
            a.snack("새 영상을 모두 봤어요로 표시했어요", "✅")
            render(list, false)
        })
        col.addView(chips)
        if (onlyNew) {
            if (fresh.isEmpty()) {
                col.addView(Rows.state(a, "🎉", "새 영상을 다 봤어요", "구독한 채널에 새 영상이 올라오면 여기에 모이고\n알림으로도 알려 드려요."))
                col.addView(Ui.pill(a, null, "전체 최근 영상 보기") { onlyNew = false; userPicked = true; render(list, false) }, Ui.lp(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            } else {
                Fill.list(col, fresh, 4, 4) { v -> Rows.big(a, v, true) { a.openVideo(it.id, 0, it) } }
            }
        } else {
            val ids = fresh.map { it.id }.toHashSet()
            Fill.list(col, list, 4, 4) { v -> Rows.big(a, v, v.id in ids) { a.openVideo(it.id, 0, it) } }
        }
    }
}

/** [내 페이지] — 최근 본 영상 · 구독한 채널 · 설정 */
class MePage(private val a: MainActivity) {
    val view = FrameLayout(a)
    private val scroll = ScrollView(a)
    private val col = Ui.lin(a)

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(col)
        view.addView(scroll, Ui.flp(-1, -1))
    }

    fun show() {
        col.removeAllViews()
        // 프로필
        val prof = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 6)) }
        prof.addView(Ui.emo(a, "😊", 34f).apply { background = Ui.oval(Ui.soft) }, Ui.lp(Ui.dp(a, 64), Ui.dp(a, 64)))
        val t = Ui.lin(a)
        t.addView(Ui.tv(a, "내 ${Brand.name}", 22f, Ui.fg, Ui.title(a)))
        t.addView(Ui.tv(a, "로그인 없이 기록과 구독을 이 폰에만 저장해요", 12.5f, Ui.fg2, null, 2).apply { setPadding(0, Ui.dp(a, 5), 0, 0) })
        prof.addView(t, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 14) })
        col.addView(prof)

        // 최근 본 영상
        val hist = Prefs.history()
        col.addView(Rows.section(a, "🕘", "최근 본 영상", if (hist.isEmpty()) null else Rows.textBtn(a, "모두 지우기", Ui.fg2) {
            Prefs.clearHistory()
            show()
        }))
        if (hist.isEmpty()) {
            col.addView(Ui.tv(a, "아직 본 영상이 없어요", 13.5f, Ui.fg3, null).apply { setPadding(Ui.dp(a, 16), 0, 0, Ui.dp(a, 6)) })
        } else {
            cards(hist.take(20))
        }

        // 나중에 볼 동영상 · 좋아요 표시한 동영상 (유튜브 '내 페이지' 재생목록처럼)
        shelf("💾", "나중에 볼 동영상", "later", Prefs.later(), "영상 화면의 [저장]을 누르면 여기에 모여요")
        shelf("👍", "좋아요 표시한 동영상", "liked", Prefs.liked(), "영상 화면의 [👍]를 누르면 여기에 모여요")

        // 구독한 채널
        val subs = Prefs.subs()
        col.addView(Rows.section(a, "📺", "구독한 채널 ${subs.size}", Rows.textBtn(a, "가져오기") { a.importGuide() }))
        if (subs.isEmpty()) {
            col.addView(Ui.tv(a, "영상 화면에서 [구독]을 누르면 여기에 생겨요", 13.5f, Ui.fg3, null).apply { setPadding(Ui.dp(a, 16), 0, 0, Ui.dp(a, 6)) })
        }
        // 구독이 많아도 보이는 만큼만 (아래 설정 칸은 그대로 맨 아래)
        val subsBox = Ui.lin(a)
        col.addView(subsBox)
        Fill.list(subsBox, subs, 12, 10) { c ->
            val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8)) }
            r.addView(Rows.avatar(a, c.avatar, c.name, 40), Ui.lp(Ui.dp(a, 40), Ui.dp(a, 40)))
            r.addView(Ui.tv(a, c.name, 15f, Ui.fg, Ui.semi(a), 1), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })
            r.addView(Rows.textBtn(a, "구독 취소", Ui.fg2) {
                Prefs.toggleSub(c)
                Yt.clearFeed()
                show()
            })
            Ui.press(r, null, 0f)
            r.setOnClickListener { a.openChannel(c.url) }
            r
        }

        // 설정
        col.addView(Rows.section(a, "⚙️", "설정"))
        col.addView(menu("🎧", "이어폰·소리", AudioOut.route().third) { a.openSettings() })
        col.addView(menu("🚗", "안드로이드 오토에서 쓰기", "카튜브로 오토 화면에 영상 띄우기") { Settings.carHelp(a) })
        col.addView(View(a), Ui.lp(-1, Ui.dp(a, 30)))
    }

    private fun shelf(emoji: String, title: String, key: String, list: List<Vid>, empty: String) {
        col.addView(Rows.section(a, emoji, if (list.isEmpty()) title else "$title ${list.size}", if (list.isEmpty()) null else Rows.textBtn(a, "모두 지우기", Ui.fg2) {
            android.app.AlertDialog.Builder(a)
                .setMessage("$title 목록을 모두 지울까요?")
                .setPositiveButton("지우기") { _, _ ->
                    Prefs.clearList(key)
                    show()
                }
                .setNegativeButton("취소", null)
                .show()
        }))
        if (list.isEmpty()) {
            col.addView(Ui.tv(a, empty, 13.5f, Ui.fg3, null).apply { setPadding(Ui.dp(a, 16), 0, 0, Ui.dp(a, 6)) })
            return
        }
        cards(list.take(50))
    }

    /** 가로로 넘기는 카드 줄 (보이는 만큼만 그림) */
    private fun cards(list: List<Vid>) {
        val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val row = Ui.lin(a, false).apply { setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 6), 0) }
        Fill.list(row, list, 4, 4) { v -> Rows.card(a, v) { a.openVideo(it.id, 0, it) }.apply { layoutParams = Ui.lp(-2, -2).apply { marginEnd = Ui.dp(a, 10) } } }
        hs.addView(row)
        col.addView(hs)
    }

    private fun menu(emoji: String, title: String, sub: String, onClick: () -> Unit): View {
        val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12)) }
        r.addView(Ui.emo(a, emoji, 20f).apply { background = Ui.oval(Ui.soft) }, Ui.lp(Ui.dp(a, 40), Ui.dp(a, 40)))
        val t = Ui.lin(a)
        t.addView(Ui.tv(a, title, 15f, Ui.fg, Ui.semi(a)))
        t.addView(Ui.tv(a, sub, 12.5f, Ui.fg2, null, 2).apply { setPadding(0, Ui.dp(a, 3), 0, 0) })
        r.addView(t, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })
        Ui.press(r, null, 0f)
        r.setOnClickListener { onClick() }
        return r
    }
}

/**
 * [홈] — 유튜브 웹 홈은 로그인·시청 기록이 없으면 비어 있어서 깃털 튜브가 직접 만듦
 * 칩: 전체(구독 새 영상 + 맞춤 추천) · 음악 · 게임 · 실시간 · 팟캐스트 · 영화 (유튜브 인기 목록)
 */
class HomePage(private val a: MainActivity) {
    val view = FrameLayout(a)
    private val scroll = ScrollView(a)
    private val col = Ui.lin(a)
    private val chipRow = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val list = Ui.lin(a)
    private var key = ALL
    private var token = 0
    private var shown = false

    init {
        scroll.isVerticalScrollBarEnabled = false
        val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        chipRow.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 12))
        hs.addView(chipRow)
        col.addView(hs)
        col.addView(list)
        scroll.addView(col)
        view.addView(scroll, Ui.flp(-1, -1))
    }

    fun show() {
        if (!shown) {
            shown = true
            renderChips(Yt.kiosks())
            Yt.io.execute {
                val k = Yt.kiosks()
                a.runOnUiThread { renderChips(k) }
            }
        }
        load(key, false)
    }

    fun toTop() {
        scroll.smoothScrollTo(0, 0)
    }

    private fun renderChips(kiosks: List<String>) {
        chipRow.removeAllViews()
        chip("전체", ALL)
        kiosks.forEach { id ->
            val (e, label) = Yt.kioskLabel(id)
            chip("$e $label", id)
        }
    }

    private fun chip(label: String, k: String) {
        val on = k == key
        val tv = Ui.tv(a, label, 14f, if (on) Ui.bg else Ui.fg, Ui.semi(a)).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0)
            Ui.press(this, Ui.rect(if (on) Ui.fg else Ui.soft, Ui.dp(a, 10).toFloat()), Ui.dp(a, 10).toFloat())
            setOnClickListener {
                if (key == k) load(k, true) else {
                    key = k
                    renderChips(Yt.kiosks())
                    load(k, false)
                }
            }
        }
        chipRow.addView(tv, Ui.lp(-2, Ui.dp(a, 34)).apply { marginEnd = Ui.dp(a, 8) })
    }

    fun load(k: String, fresh: Boolean) {
        val t = ++token
        // 앱을 다시 열면 지난번 홈을 바로 보여 주고(오래됐으면 뒤에서 새로 받음), 처음일 때만 '고르는 중'
        val stale = if (k == ALL && !fresh) Yt.forYouStale() else null
        val showedStale = stale != null
        if (stale != null) {
            renderAll(Yt.feedStale().orEmpty(), stale, null)
        } else {
            shownKey = null
            list.removeAllViews()
            list.addView(Rows.state(a, "⏳", "영상을 고르는 중이에요", if (k == ALL) "최근 본 영상과 구독한 채널을 둘러보고 있어요" else "유튜브 인기 목록을 받고 있어요"))
        }
        // 맞춤 추천·구독 새 영상이 아직 새것이면 유튜브에 다시 묻지 않음
        if (k == ALL && !fresh && Yt.forYouCached() != null && (Prefs.subs().isEmpty() || Yt.feedCached() != null)) return
        Yt.io.execute {
            if (k == ALL) {
                val subs = try { Yt.feed(Prefs.subs(), fresh) } catch (_: Throwable) { emptyList() }
                val mix = try { Yt.forYou(fresh) } catch (_: Throwable) { emptyList() }
                val pop = if (subs.isEmpty() && mix.isEmpty()) {
                    val m = Yt.kiosks().firstOrNull { it.contains("music", true) } ?: Yt.kiosks().firstOrNull()
                    try { m?.let { Yt.kiosk(it) } } catch (_: Throwable) { null }
                } else null
                a.runOnUiThread {
                    a.updateSubsBadge()
                    if (t != token) return@runOnUiThread
                    // 지난번 홈을 내려 보는 중이면 갑자기 바꾸지 않음 (다음에 열 때 새 목록)
                    if (showedStale && scroll.scrollY > Ui.dp(a, 40)) return@runOnUiThread
                    renderAll(subs, mix, pop)
                }
            } else {
                val r = runCatching { Yt.kiosk(k, fresh) }
                a.runOnUiThread {
                    if (t != token) return@runOnUiThread
                    shownKey = null
                    list.removeAllViews()
                    r.onSuccess { l ->
                        if (l.isEmpty()) list.addView(Rows.state(a, "🌱", "지금은 목록이 비어 있어요", "조금 뒤에 다시 와 주세요"))
                        else Fill.list(list, l, 3, 4) { v -> Rows.big(a, v) { a.openVideo(it.id, 0, it) } }
                    }.onFailure { e -> list.addView(fail(e)) }
                }
            }
        }
    }

    private fun fail(e: Throwable): View = if ((e.message ?: "").contains("bot", true))
        Rows.state(a, "🚧", "유튜브가 잠시 막았어요", "이 인터넷 연결에서 요청이 많았대요.\n조금 뒤에 다시 시도해 주세요")
    else Rows.state(a, "📡", "목록을 못 가져왔어요", "인터넷 연결을 확인하고 칩을 한 번 더 눌러 주세요")

    /** 지금 그려 둔 홈 (같은 목록이면 다시 그리지 않음 → 앱으로 돌아와도 보던 자리 그대로) */
    private var shownKey: String? = null

    private fun renderAll(subsAll: List<Vid>, mix: List<Vid>, pop: List<Vid>?) {
        val key = "${System.identityHashCode(subsAll)}/${System.identityHashCode(mix)}/${pop?.let { System.identityHashCode(it) }}/${Prefs.history().firstOrNull()?.id}/${Prefs.newClearedAt}"
        if (key == shownKey && list.childCount > 0) return
        shownKey = key
        list.removeAllViews()
        val subs = subsAll.take(30)
        if (subs.isNotEmpty()) {
            val fresh = NewVideos.of(subs)
            val show = if (fresh.isNotEmpty()) fresh else subs
            list.addView(
                if (fresh.isNotEmpty()) Rows.section(a, "🆕", "구독 채널 새 영상 ${fresh.size}", Rows.textBtn(a, "모두 보기") { a.openSubsNew() })
                else Rows.section(a, "📺", "구독 최근 영상", Rows.textBtn(a, "모두 보기") { a.selectTab(MainActivity.Tab.SUBS, true) }),
            )
            val hs = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
            val row = Ui.lin(a, false).apply { setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 6), Ui.dp(a, 6)) }
            Fill.list(row, show, 4, 4) { v -> Rows.card(a, v) { a.openVideo(it.id, 0, it) }.apply { layoutParams = Ui.lp(-2, -2).apply { marginEnd = Ui.dp(a, 10) } } }
            hs.addView(row)
            list.addView(hs)
        }
        if (mix.isNotEmpty()) {
            list.addView(Rows.section(a, "✨", "맞춤 추천", Rows.textBtn(a, "새로 고침") { load(ALL, true) }))
            Fill.list(list, mix, 3, 4) { v -> Rows.big(a, v) { a.openVideo(it.id, 0, it) } }
        }
        if (subs.isEmpty() && mix.isEmpty()) {
            val next = if (pop.isNullOrEmpty()) "위 검색이나 음악·게임 칩부터 시작해 보세요." else "위 검색이나 아래 인기 영상부터 시작해 보세요."
            list.addView(Rows.state(a, "👋", "${Brand.name}에 오신 걸 환영해요", "영상을 보면 비슷한 영상을 여기서 추천해 드려요.\n$next"))
            if (!pop.isNullOrEmpty()) {
                list.addView(Rows.section(a, "🔥", "지금 인기 음악"))
                Fill.list(list, pop, 3, 4) { v -> Rows.big(a, v) { a.openVideo(it.id, 0, it) } }
            }
        }
    }

    companion object {
        const val ALL = "all"
    }
}
