package com.featherx.tube

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.schabi.newpipe.extractor.stream.Frameset

/**
 * 진행 막대 위 표시 — 많이 다시 본 구간 그래프(흰 물결) + 건너뛰기 구간(색 띠)
 * 막대 위에 겹쳐 그리기만 하고 손가락은 받지 않음
 */
class TimelineMarks(c: Context) : View(c) {
    var durationMs = 0L
        set(v) { field = v; invalidate() }
    var heat: Replays.Heat? = null
        set(v) { field = v; invalidate() }
    var segs: List<Sb.Seg> = emptyList()
        set(v) { field = v; invalidate() }
    var cats: Set<String> = emptySet()
        set(v) { field = v; invalidate() }

    /** 막대 양 끝 여백 (진행 막대 손잡이 반지름만큼) */
    var inset = Ui.dp(c, 8).toFloat()
    private val stripH = Ui.dp(c, 3).toFloat()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAAFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = Ui.dp(c, 1).toFloat() }
    private val segPaint = Paint()
    private val path = Path()

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(cv: Canvas) {
        val d = durationMs
        if (d <= 0) return
        val w = width - inset * 2
        if (w <= 0) return
        val h = height.toFloat()
        val base = h - stripH - Ui.dp(context, 2)
        heat?.let { hm ->
            if (hm.score.isEmpty()) return@let
            path.reset()
            path.moveTo(inset, base)
            for (i in hm.score.indices) {
                val mid = (hm.starts[i] + hm.ends[i]) / 2.0
                val x = inset + (w * (mid / d)).toFloat().coerceIn(0f, w)
                path.lineTo(x, base - base * hm.score[i])
            }
            path.lineTo(inset + w, base)
            path.close()
            cv.drawPath(path, fill)
            cv.drawPath(path, edge)
        }
        for (s in segs) {
            if (s.cat !in cats) continue
            segPaint.color = Sb.color(s.cat)
            val x1 = inset + w * (s.start.toFloat() / d).coerceIn(0f, 1f)
            val x2 = inset + w * (minOf(s.end, d).toFloat() / d).coerceIn(0f, 1f)
            cv.drawRect(x1, h - stripH, maxOf(x2, x1 + 2f), h, segPaint)
        }
    }
}

/**
 * 진행 막대를 끌 때 위에 뜨는 미리보기 (장면 그림 · 시간 · 챕터 이름)
 * 장면 그림은 유튜브가 주는 '스토리보드'(장면 모음 그림 한 장)에서 잘라 씀 — 끄는 동안만 받음
 */
class SeekPreview(private val a: MainActivity) : LinearLayout(a) {
    private val img = ImageView(a)
    private val time = Ui.tv(a, "", 14f, Color.WHITE, Ui.semi(a))
    private val chap = Ui.tv(a, "", 12f, 0xFFE5E8EB.toInt(), null, 1)
    private var frames: Frameset? = null
    private var token = 0
    private var shownUrl: String? = null
    private var sheet: Bitmap? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        isClickable = false
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.background = Ui.rect(Color.BLACK, Ui.dp(a, 8).toFloat())
        img.clipToOutline = true
        img.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        addView(img, Ui.lp(Ui.dp(a, 160), Ui.dp(a, 90)))
        time.setShadowLayer(4f, 0f, 1f, Color.BLACK)
        chap.setShadowLayer(4f, 0f, 1f, Color.BLACK)
        chap.gravity = Gravity.CENTER
        addView(time, Ui.lp(-2, -2).apply { topMargin = Ui.dp(a, 4) })
        addView(chap, Ui.lp(Ui.dp(a, 180), -2))
    }

    /** 이 영상의 장면 모음 — 폭 160px 언저리 것 */
    fun setFrames(list: List<Frameset>?) {
        frames = list.orEmpty().filter { it.urls.isNotEmpty() && it.durationPerFrame > 0 && it.frameWidth > 0 && it.frameHeight > 0 && it.framesPerPageX > 0 && it.framesPerPageY > 0 }
            .minByOrNull { Math.abs(it.frameWidth - 160) }
        sheet = null
        shownUrl = null
        img.visibility = if (frames == null) View.GONE else View.VISIBLE
    }

    /** @param x 막대 위 손가락 위치 (부모 기준 px), @param bottom 미리보기 아래 끝 (부모 기준 px) */
    fun show(posMs: Long, chapter: String?, x: Float, bottom: Float, parentW: Int) {
        time.text = Fmt.dur(posMs / 1000).ifEmpty { "0:00" }
        chap.text = chapter ?: ""
        chap.visibility = if (chapter.isNullOrEmpty()) View.GONE else View.VISIBLE
        visibility = View.VISIBLE
        measure(MeasureSpec.makeMeasureSpec(parentW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val w = measuredWidth
        val lp = layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = (x - w / 2f).toInt().coerceIn(Ui.dp(a, 6), maxOf(Ui.dp(a, 6), parentW - w - Ui.dp(a, 6)))
        lp.topMargin = (bottom - measuredHeight).toInt().coerceAtLeast(0)
        layoutParams = lp
        frame(posMs)
    }

    fun hide() {
        visibility = View.GONE
        token++
    }

    private fun frame(posMs: Long) {
        val f = frames ?: return
        val perPage = (f.framesPerPageX * f.framesPerPageY).coerceAtLeast(1)
        val n = (posMs / f.durationPerFrame).toInt().coerceIn(0, maxOf(0, f.totalCount - 1))
        val page = (n / perPage).coerceAtMost(f.urls.size - 1)
        val rel = n % perPage
        val col = rel % f.framesPerPageX
        val row = rel / f.framesPerPageX
        val url = f.urls[page]
        val t = ++token
        val have = sheet
        if (url == shownUrl && have != null) {
            crop(have, f, col, row)
            return
        }
        Yt.io.execute {
            val b = Img.get(url, 4096)
            post {
                if (t != token || b == null) return@post
                sheet = b
                shownUrl = url
                crop(b, f, col, row)
            }
        }
    }

    private fun crop(b: Bitmap, f: Frameset, col: Int, row: Int) {
        val scale = b.width.toFloat() / (f.frameWidth * f.framesPerPageX)
        val fw = (f.frameWidth * scale).toInt().coerceAtLeast(1)
        val fh = (f.frameHeight * scale).toInt().coerceAtLeast(1)
        val x = (col * f.frameWidth * scale).toInt()
        val y = (row * f.frameHeight * scale).toInt()
        if (x + fw > b.width || y + fh > b.height) return
        try {
            img.setImageBitmap(Bitmap.createBitmap(b, x, y, fw, fh))
        } catch (_: Throwable) {
        }
    }
}
