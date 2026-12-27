package com.featherx.tube

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * 깃털 튜브 디자인
 * - 뼈대는 유튜브 앱(흰/검정 바탕, 큰 썸네일, 둥근 칩, 아래 탭)
 * - 글꼴·색은 우리 스타일: 제목 페이퍼로지, 본문 프리텐다드, 아이콘 감초 토스페이스, 토스 회색·빨강·파랑
 */
object Ui {
    var dark = false
        private set

    fun init(c: Context) {
        dark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    val bg get() = if (dark) 0xFF0F0F0F.toInt() else 0xFFFFFFFF.toInt()
    val soft get() = if (dark) 0xFF272727.toInt() else 0xFFF2F4F6.toInt()
    val fg get() = if (dark) 0xFFF1F1F1.toInt() else 0xFF191F28.toInt()
    val fg2 get() = if (dark) 0xFFAAAAAA.toInt() else 0xFF6B7684.toInt()
    val fg3 get() = if (dark) 0xFF717171.toInt() else 0xFF8B95A1.toInt()
    val line get() = if (dark) 0xFF303030.toInt() else 0xFFE5E8EB.toInt()
    val ripple get() = if (dark) 0x33FFFFFF else 0x1A000000
    val blueSoft get() = if (dark) 0xFF1B2A44.toInt() else 0xFFE8F3FF.toInt()
    val redSoft get() = if (dark) 0xFF3A1D21.toInt() else 0xFFFFEEEF.toInt()
    const val RED = 0xFFF04452.toInt()
    const val BLUE = 0xFF3182F6.toInt()

    private val faces = java.util.concurrent.ConcurrentHashMap<Int, Typeface>()
    private fun face(c: Context, id: Int): Typeface = faces.getOrPut(id) {
        try { c.resources.getFont(id) } catch (_: Exception) { Typeface.DEFAULT }
    }

    fun reg(c: Context) = face(c, R.font.pretendard_regular)
    fun semi(c: Context) = face(c, R.font.pretendard_semibold)
    fun title(c: Context) = face(c, R.font.paperlogy_bold)
    fun titleM(c: Context) = face(c, R.font.paperlogy_medium)
    fun emoji(c: Context) = face(c, R.font.tossface)

    fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun dp(c: Context, v: Int): Int = dp(c, v.toFloat())

    fun tv(c: Context, s: CharSequence = "", sp: Float = 14f, color: Int = fg, face: Typeface? = null, lines: Int = 0): TextView =
        TextView(c).apply {
            setText(s)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            typeface = face ?: reg(c)
            includeFontPadding = false
            if (lines > 0) {
                maxLines = lines
                ellipsize = TextUtils.TruncateAt.END
            }
        }

    /** 토스페이스 그림 글자 */
    fun emo(c: Context, e: String, sp: Float): TextView = tv(c, e, sp, fg, emoji(c)).apply { gravity = Gravity.CENTER }

    fun rect(color: Int, r: Float, strokeW: Int = 0, strokeColor: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = r
        if (strokeW > 0) setStroke(strokeW, strokeColor)
    }

    fun oval(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** 누르면 물결 */
    fun press(v: View, content: Drawable?, r: Float) {
        v.background = RippleDrawable(ColorStateList.valueOf(ripple), content, rect(0xFFFFFFFF.toInt(), r))
        v.isClickable = true
    }

    /** 모서리를 둥글게 잘라 보여 줌 (썸네일·프로필) */
    fun clip(v: View, r: Float, color: Int = soft) {
        v.background = rect(color, r)
        v.outlineProvider = ViewOutlineProvider.BACKGROUND
        v.clipToOutline = true
    }

    fun clipCircle(v: View, color: Int = soft) {
        v.background = oval(color)
        v.outlineProvider = ViewOutlineProvider.BACKGROUND
        v.clipToOutline = true
    }

    fun icon(c: Context, res: Int, tint: Int = fg, size: Int = 44, pad: Int = 10, desc: String = "", onClick: ((View) -> Unit)? = null): ImageView =
        ImageView(c).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(tint)
            val p = dp(c, pad)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(dp(c, size), dp(c, size))
            contentDescription = desc
            if (onClick != null) {
                press(this, null, dp(c, size / 2).toFloat())
                setOnClickListener(onClick)
            }
        }

    /** 둥근 칩 (토스페이스 그림 + 글) */
    fun pill(c: Context, emoji: String?, label: String, bgColor: Int = soft, fgColor: Int = fg, onClick: (View) -> Unit): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, if (emoji != null) 12 else 16), 0, dp(c, 16), 0)
            minimumHeight = dp(c, 36)
            if (emoji != null) addView(emo(c, emoji, 15f), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(c, 6) })
            addView(tv(c, label, 13.5f, fgColor, semi(c)).apply { tag = "label" })
            press(this, rect(bgColor, dp(c, 18).toFloat()), dp(c, 18).toFloat())
            setOnClickListener(onClick)
        }

    fun lin(c: Context, vertical: Boolean = true, gravity: Int = Gravity.NO_GRAVITY): LinearLayout = LinearLayout(c).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
    fun flp(w: Int, h: Int, g: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, g)

    fun detach(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }
}

/**
 * 긴 목록은 화면 가까이 올 때 조금씩 붙임 (홈·구독·내 페이지·다음 동영상)
 * - 처음엔 몇 개만 그리고, 세로는 화면 두 장 아래·가로는 화면 두 장 반 오른쪽까지만 미리 붙여 둠
 * - 안 보는 영상의 썸네일은 받지도 않음 → 첫 화면이 빨리 뜨고, 스크롤이 부드럽고, 데이터·메모리를 아낌
 */
object Fill {
    fun <T> list(host: LinearLayout, items: List<T>, first: Int, step: Int, make: (T) -> View) {
        val gen = ((host.getTag(R.id.tube_fill) as? Int) ?: 0) + 1
        host.setTag(R.id.tube_fill, gen)
        val f = Filler(host, items, step.coerceAtLeast(1), make, gen)
        f.add(first.coerceAtLeast(1))
        if (!f.done()) f.start()
    }

    private class Filler<T>(
        val host: LinearLayout,
        val items: List<T>,
        val step: Int,
        val make: (T) -> View,
        val gen: Int,
    ) : ViewTreeObserver.OnScrollChangedListener, ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
        private var n = 0
        private var last: View? = null
        private val loc = IntArray(2)
        private val horizontal = host.orientation == LinearLayout.HORIZONTAL
        private var vto: ViewTreeObserver? = null

        fun done() = n >= items.size

        fun add(k: Int) {
            val end = minOf(items.size, n + k)
            while (n < end) {
                val v = make(items[n])
                host.addView(v)
                last = v
                n++
            }
        }

        fun start() {
            host.addOnAttachStateChangeListener(this)
            if (host.isAttachedToWindow) listen()
        }

        private fun listen() {
            val o = host.viewTreeObserver
            if (vto === o && o.isAlive) return
            unlisten()
            vto = o
            o.addOnScrollChangedListener(this)
            o.addOnGlobalLayoutListener(this)
        }

        private fun unlisten() {
            vto?.let {
                if (it.isAlive) {
                    it.removeOnScrollChangedListener(this)
                    it.removeOnGlobalLayoutListener(this)
                }
            }
            vto = null
        }

        private fun stop() {
            unlisten()
            host.removeOnAttachStateChangeListener(this)
        }

        override fun onViewAttachedToWindow(v: View) {
            listen()
            host.post { check() }
        }

        override fun onViewDetachedFromWindow(v: View) = unlisten()
        override fun onScrollChanged() = check()
        override fun onGlobalLayout() = check()

        private fun check() {
            // 목록을 새로 그렸으면(다른 목록·불러오는 중 표시) 이 목록은 그만 붙임
            if (host.getTag(R.id.tube_fill) != gen || last?.parent !== host || done()) {
                stop()
                return
            }
            if (!host.isShown || host.width == 0) return
            host.getLocationInWindow(loc)
            val dm = host.resources.displayMetrics
            val near = if (horizontal) loc[0] + host.width < dm.widthPixels * 2.5f else loc[1] + host.height < dm.heightPixels * 2f
            if (near) {
                add(step)
                if (done()) stop()
            }
        }
    }
}

/** 16:9 등 비율을 지키는 틀 */
class Ratio(c: Context, private val ratio: Float = 16f / 9f) : FrameLayout(c) {
    /** true면 비율 대신 부모를 꽉 채움 (전체 화면) */
    var fill = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        if (fill || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || w == 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((w / ratio).toInt(), MeasureSpec.EXACTLY),
        )
    }
}

/** 썸네일 받기 — 작게 줄여 메모리에 잠깐 (라이브러리 없이) */
object Img {
    private val mem = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 10).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(3, PlayLog.threads("tube-img", Thread.NORM_PRIORITY - 1))
    private val main = Handler(Looper.getMainLooper())

    fun load(v: ImageView, url: String?, maxW: Int = 720) {
        v.tag = url
        if (url.isNullOrEmpty()) {
            v.setImageDrawable(null)
            return
        }
        mem.get(url)?.let {
            v.setImageBitmap(it)
            return
        }
        v.setImageDrawable(null)
        pool.execute {
            val b = fetch(url, maxW)
            main.post {
                if (b != null) mem.put(url, b)
                if (v.tag == url && b != null) {
                    v.alpha = 0f
                    v.setImageBitmap(b)
                    v.animate().alpha(1f).setDuration(150).start()
                }
            }
        }
    }

    fun get(url: String, maxW: Int = 720): Bitmap? = mem.get(url) ?: fetch(url, maxW)?.also { mem.put(url, it) }

    private fun fetch(url: String, maxW: Int): Bitmap? {
        // 라디오 방송 그림은 앱이 그림
        if (url.startsWith(Radio.ART)) return Net.ctx?.let { c -> try { Radio.art(c, url, maxW.coerceIn(160, 720)) } catch (_: Throwable) { null } }
        val bytes = Net.bytes(url, 4 shl 20) ?: return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var s = 1
            while (o.outWidth / (s * 2) >= maxW) s *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = s
                inPreferredConfig = Bitmap.Config.RGB_565
            })
        } catch (_: Throwable) {
            null
        }
    }
}
