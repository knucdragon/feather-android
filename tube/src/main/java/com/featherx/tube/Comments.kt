package com.featherx.tube

import android.graphics.Color
import android.text.Html
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.Description

/** 글 속 링크·시간(1:23)을 누를 수 있게 — 설명·댓글 같이 씀 */
object Links {
    private val TS = Regex("(?<![\\d:])(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?![\\d:])")

    private class Tap(val f: () -> Unit) : ClickableSpan() {
        override fun onClick(widget: View) = f()
        override fun updateDrawState(ds: TextPaint) {
            ds.color = ds.linkColor
            ds.isUnderlineText = false
        }
    }

    fun of(d: Description?, onUrl: (String) -> Unit, onSeek: (Long) -> Unit): CharSequence {
        if (d == null) return ""
        return of(d.content() ?: "", d.type() == Description.Type.HTML, onUrl, onSeek)
    }

    fun of(text: String, html: Boolean, onUrl: (String) -> Unit, onSeek: (Long) -> Unit): CharSequence {
        val base: Spanned = if (html) Html.fromHtml(text, Html.FROM_HTML_MODE_COMPACT) else SpannableString(text)
        val sb = SpannableStringBuilder(base)
        // 끝에 붙는 빈 줄 정리
        while (sb.isNotEmpty() && sb[sb.length - 1] == '\n') sb.delete(sb.length - 1, sb.length)
        sb.getSpans(0, sb.length, URLSpan::class.java).forEach { u ->
            val st = sb.getSpanStart(u)
            val en = sb.getSpanEnd(u)
            val fl = sb.getSpanFlags(u)
            sb.removeSpan(u)
            val url = u.url ?: return@forEach
            val full = if (url.startsWith("/")) "https://www.youtube.com$url" else url
            sb.setSpan(Tap { onUrl(full) }, st, en, fl)
        }
        TS.findAll(sb).forEach { m ->
            val st = m.range.first
            val en = m.range.last + 1
            if (sb.getSpans(st, en, ClickableSpan::class.java).isNotEmpty()) return@forEach
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val ms = (h * 3600L + m.groupValues[2].toInt() * 60L + m.groupValues[3].toInt()) * 1000L
            sb.setSpan(Tap { onSeek(ms) }, st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    /** t=83 · t=83s · t=1m23s · start=83 → ms */
    fun timeOf(t: String?): Long? {
        if (t.isNullOrEmpty()) return null
        t.toLongOrNull()?.let { return it * 1000 }
        val m = Regex("(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?").matchEntire(t) ?: return null
        val sec = (m.groupValues[1].toLongOrNull() ?: 0) * 3600 + (m.groupValues[2].toLongOrNull() ?: 0) * 60 + (m.groupValues[3].toLongOrNull() ?: 0)
        return if (sec > 0) sec * 1000 else null
    }
}

/**
 * 댓글 — 로그인 없이 읽기 (유튜브 앱처럼 영상 정보 아래 카드 → 누르면 플레이어 아래 댓글 창)
 * 인기 댓글 순 · 아래로 내리면 더 불러옴 · 답글 펼치기 · 글 속 시간(1:23)을 누르면 그 자리로
 */
class Comments(
    private val a: MainActivity,
    private val onUrl: (String) -> Unit,
    private val onSeek: (Long) -> Unit,
    private val onOpen: () -> Unit,
    private val onClose: () -> Unit,
) {
    val card = Ui.lin(a)
    val panel = Ui.lin(a)
    private val list = Ui.lin(a)
    private val scroll = ScrollView(a)
    private val headCount = Ui.tv(a, "", 14f, Ui.fg2, null)
    private val foot = Ui.lin(a, false, Gravity.CENTER)

    private var vid: String? = null
    private val items = ArrayList<CommentsInfoItem>()
    private var next: Page? = null
    private var count = -1
    private var loading = false
    private var failed = false
    private var disabled = false
    private var token = 0

    var isOpen = false
        private set

    init {
        // 카드 (영상 정보 아래)
        card.background = Ui.rect(Ui.soft, Ui.dp(a, 14).toFloat())
        card.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12))
        Ui.press(card, Ui.rect(Ui.soft, Ui.dp(a, 14).toFloat()), Ui.dp(a, 14).toFloat())
        card.setOnClickListener {
            when {
                disabled || loading -> Unit
                failed -> vid?.let { id -> vid = null; load(id) }
                else -> open()
            }
        }

        // 댓글 창
        panel.setBackgroundColor(Ui.bg)
        panel.isClickable = true
        panel.elevation = Ui.dp(a, 4).toFloat()
        val head = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6)) }
        head.addView(Ui.tv(a, "댓글", 18f, Ui.fg, Ui.title(a)))
        head.addView(headCount, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 8) })
        head.addView(Ui.icon(a, R.drawable.ic_close, Ui.fg, desc = "닫기") { close() })
        panel.addView(head, Ui.lp(-1, Ui.dp(a, 52)))
        panel.addView(View(a).apply { setBackgroundColor(Ui.line) }, Ui.lp(-1, 1))
        scroll.isVerticalScrollBarEnabled = false
        val inner = Ui.lin(a)
        inner.addView(list)
        foot.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 40))
        inner.addView(foot, Ui.lp(-1, -2))
        scroll.addView(inner)
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!loading && Page.isValid(next) && y + scroll.height > inner.height - Ui.dp(a, 900)) more()
        }
        panel.addView(scroll, Ui.lp(-1, 0, 1f))
        renderCard()
    }

    /** 영상이 바뀜: 이전 영상 댓글을 바로 지우고 '불러오는 중'으로 (실제로 받는 건 load) */
    fun prepare(id: String) {
        token++
        vid = null
        items.clear()
        next = null
        count = -1
        failed = false
        disabled = false
        loading = true
        list.removeAllViews()
        renderCard()
        renderFoot()
    }

    /** 그 영상 댓글을 받아 둠 (카드에 첫 댓글) — 이미 받았거나 받는 중이면 그대로 */
    fun load(id: String) {
        if (id == vid && !failed) return
        vid = id
        items.clear()
        next = null
        count = -1
        failed = false
        disabled = false
        loading = true
        val t = ++token
        list.removeAllViews()
        renderCard()
        renderFoot()
        Yt.io.execute {
            val r = runCatching { CommentsInfo.getInfo(ServiceList.YouTube, Yt.watchUrl(id)) }
            a.runOnUiThread {
                if (t != token) return@runOnUiThread
                loading = false
                r.onSuccess { ci ->
                    disabled = ci.isCommentsDisabled
                    count = ci.commentsCount
                    items.addAll(ci.relatedItems.orEmpty())
                    next = ci.nextPage
                    failed = items.isEmpty() && !disabled && ci.errors.isNotEmpty()
                }.onFailure { failed = true }
                renderCard()
                if (isOpen) {
                    list.removeAllViews()
                    items.forEach { list.addView(row(it, false)) }
                }
                renderFoot()
            }
        }
    }

    fun clear() {
        token++
        vid = null
        items.clear()
        list.removeAllViews()
        close()
    }

    private fun more() {
        val id = vid ?: return
        val pg = next ?: return
        loading = true
        renderFoot()
        val t = token
        Yt.io.execute {
            val r = runCatching { CommentsInfo.getMoreItems(ServiceList.YouTube, Yt.watchUrl(id), pg) }
            a.runOnUiThread {
                if (t != token) return@runOnUiThread
                loading = false
                r.onSuccess { p ->
                    val add = p.items.orEmpty()
                    items.addAll(add)
                    add.forEach { list.addView(row(it, false)) }
                    next = p.nextPage
                }.onFailure { next = null }
                renderFoot()
            }
        }
    }

    fun open() {
        if (isOpen) return
        isOpen = true
        list.removeAllViews()
        items.forEach { list.addView(row(it, false)) }
        renderFoot()
        scroll.scrollTo(0, 0)
        onOpen()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        Ui.detach(panel)
        onClose()
    }

    // ── 그리기 ──
    private fun countText(): String = if (count > 0) Fmt.num(count.toLong()) else if (items.isNotEmpty()) "${items.size}+" else ""

    private fun renderCard() {
        card.removeAllViews()
        val top = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
        top.addView(Ui.tv(a, "댓글", 14.5f, Ui.fg, Ui.semi(a)))
        top.addView(Ui.tv(a, countText(), 13.5f, Ui.fg2, null), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 6) })
        if (!disabled && !failed && !loading && items.isNotEmpty()) top.addView(Ui.icon(a, R.drawable.ic_down, Ui.fg2, size = 22, pad = 2))
        card.addView(top)
        val body: View = when {
            loading -> Ui.tv(a, "댓글을 불러오는 중이에요", 13f, Ui.fg3, null)
            disabled -> Ui.tv(a, "이 영상은 댓글을 쓸 수 없게 해 두었어요", 13f, Ui.fg3, null)
            failed -> Ui.tv(a, "댓글을 불러오지 못했어요 · 눌러서 다시 시도", 13f, Ui.fg3, null)
            items.isEmpty() -> Ui.tv(a, "아직 댓글이 없어요", 13f, Ui.fg3, null)
            else -> {
                val c = items[0]
                val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
                r.addView(avatar(Yt.image(c.uploaderAvatars, 64), 24))
                r.addView(Ui.tv(a, plain(c), 13.5f, Ui.fg, null, 2), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 10) })
                r
            }
        }
        card.addView(body, Ui.lp(-1, -2).apply { topMargin = Ui.dp(a, 8) })
        headCount.text = countText()
    }

    private fun renderFoot() {
        foot.removeAllViews()
        when {
            loading -> foot.addView(ProgressBar(a).apply { isIndeterminate = true }, Ui.lp(Ui.dp(a, 28), Ui.dp(a, 28)))
            disabled -> foot.addView(Ui.tv(a, "💬 이 영상은 댓글을 쓸 수 없게 해 두었어요", 13f, Ui.fg3, null))
            failed -> foot.addView(Rows.textBtn(a, "댓글을 불러오지 못했어요 · 다시 시도") { vid?.let { id -> vid = null; load(id) } })
            items.isEmpty() -> foot.addView(Ui.tv(a, "아직 댓글이 없어요", 13f, Ui.fg3, null))
            !Page.isValid(next) -> foot.addView(Ui.tv(a, "댓글을 모두 봤어요", 12.5f, Ui.fg3, null))
        }
    }

    private fun plain(c: CommentsInfoItem): String {
        val d = c.commentText ?: return ""
        val s = if (d.type() == Description.Type.HTML) Html.fromHtml(d.content() ?: "", Html.FROM_HTML_MODE_COMPACT).toString() else d.content() ?: ""
        return s.replace('\n', ' ').trim()
    }

    private fun avatar(url: String, size: Int): ImageView = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clipCircle(this)
        layoutParams = Ui.lp(Ui.dp(a, size), Ui.dp(a, size))
        Img.load(this, url.ifEmpty { null }, 96)
    }

    /** 댓글 한 줄 (답글이면 작게) */
    private fun row(c: CommentsInfoItem, reply: Boolean): View {
        val r = Ui.lin(a, false)
        r.setPadding(if (reply) 0 else Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 4))
        r.addView(avatar(Yt.image(c.uploaderAvatars, 96), if (reply) 26 else 34))
        val col = Ui.lin(a)
        r.addView(col, Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })

        if (c.isPinned) col.addView(Ui.tv(a, "📌 고정된 댓글", 11.5f, Ui.fg2, Ui.semi(a)).apply { setPadding(0, 0, 0, Ui.dp(a, 4)) })
        val name = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
        val who = Ui.tv(a, c.uploaderName ?: "", 12.5f, if (c.isChannelOwner) Color.WHITE else Ui.fg2, Ui.semi(a), 1)
        if (c.isChannelOwner) {
            who.background = Ui.rect(0xFF8B95A1.toInt(), Ui.dp(a, 10).toFloat())
            who.setPadding(Ui.dp(a, 7), Ui.dp(a, 2), Ui.dp(a, 7), Ui.dp(a, 2))
        }
        name.addView(who)
        if (c.isUploaderVerified) name.addView(Ui.tv(a, " ✓", 12f, Ui.fg2, Ui.semi(a)))
        // 올린 때는 한국어로 ('6 years ago' → '6년 전')
        val at = try { c.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0L } catch (_: Throwable) { 0L }
        val date = if (at > 0) Fmt.ago(at) else c.textualUploadDate ?: ""
        val when_ = listOf(date, if (c.isEdited) "(수정됨)" else "").filter { it.isNotEmpty() }.joinToString(" ")
        if (when_.isNotEmpty()) name.addView(Ui.tv(a, " · $when_", 12f, Ui.fg3, null, 1))
        col.addView(name)

        // 링크를 누를 수 있게 하면 말줄임(…)이 듣지 않아서, 전체 줄 수를 재 보고 8줄로 자름
        val text = Ui.tv(a, Links.of(c.commentText, onUrl, onSeek), 14f, Ui.fg, null).apply {
            setLineSpacing(0f, 1.3f)
            movementMethod = LinkMovementMethod.getInstance()
            setLinkTextColor(Ui.BLUE)
            setPadding(0, Ui.dp(a, 5), 0, 0)
        }
        col.addView(text)
        val moreTv = Rows.textBtn(a, "자세히 보기", Ui.fg2) { }
        moreTv.visibility = View.GONE
        moreTv.setPadding(0, Ui.dp(a, 4), Ui.dp(a, 10), Ui.dp(a, 4))
        moreTv.setOnClickListener {
            text.maxLines = Int.MAX_VALUE
            moreTv.visibility = View.GONE
        }
        col.addView(moreTv)
        text.post {
            if (text.lineCount > 8) {
                text.maxLines = 8
                moreTv.visibility = View.VISIBLE
            }
        }

        val acts = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 4)) }
        val likes = if (c.likeCount > 0) Fmt.num(c.likeCount.toLong()) else (c.textualLikeCount ?: "").takeIf { it != "0" } ?: ""
        acts.addView(Ui.emo(a, "👍", 13f))
        if (likes.isNotEmpty()) acts.addView(Ui.tv(a, likes, 12.5f, Ui.fg2, null), Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 5) })
        if (c.isHeartedByUploader) acts.addView(Ui.emo(a, "❤️", 12f), Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 14) })
        col.addView(acts)

        if (!reply && c.replyCount > 0 && Page.isValid(c.replies)) {
            val box = Ui.lin(a)
            val btn = Rows.textBtn(a, "답글 ${Fmt.num(c.replyCount.toLong())}개") { }
            btn.setOnClickListener { toggleReplies(c, box, btn) }
            col.addView(btn)
            col.addView(box)
        }
        return r
    }

    private fun toggleReplies(c: CommentsInfoItem, box: LinearLayout, btn: TextView) {
        if (box.childCount > 0) {
            box.removeAllViews()
            btn.text = "답글 ${Fmt.num(c.replyCount.toLong())}개"
            return
        }
        loadReplies(c.replies, box, btn)
    }

    private fun loadReplies(pg: Page?, box: LinearLayout, btn: TextView) {
        val id = vid ?: return
        if (!Page.isValid(pg)) return
        // 받는 중에 또 누르면 두 번 붙지 않게
        if (btn.getTag(R.id.tube_loading) == true) return
        btn.setTag(R.id.tube_loading, true)
        btn.text = "답글을 불러오는 중…"
        val t = token
        Yt.io.execute {
            val r = runCatching { CommentsInfo.getMoreItems(ServiceList.YouTube, Yt.watchUrl(id), pg) }
            a.runOnUiThread {
                btn.setTag(R.id.tube_loading, null)
                if (t != token) return@runOnUiThread
                r.onSuccess { p ->
                    (0 until box.childCount).map { box.getChildAt(it) }.filter { it.tag == "more" }.forEach { box.removeView(it) }
                    p.items.orEmpty().forEach { box.addView(row(it, true)) }
                    btn.text = "답글 숨기기"
                    if (Page.isValid(p.nextPage)) {
                        val m = Rows.textBtn(a, "답글 더보기") { }
                        m.tag = "more"
                        m.setOnClickListener { loadReplies(p.nextPage, box, m) }
                        box.addView(m)
                    }
                }.onFailure { btn.text = "답글을 불러오지 못했어요 · 다시 시도" }
            }
        }
    }
}
