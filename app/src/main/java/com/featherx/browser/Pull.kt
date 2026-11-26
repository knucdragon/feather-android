package com.featherx.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.ProgressBar

/** 웹뷰 — 맨 위에서 더 당긴 것(넘침 스크롤)을 알려 줌 (당겨서 새로 고침용) */
class FWebView(ctx: Context) : WebView(ctx) {
    var onTopOverscroll: (() -> Unit)? = null

    /**
     * 뒤에서 재생 중 — 화면이 꺼지거나 홈으로 나가 창이 가려져도 웹 엔진에는 '보이는 창'으로 알림
     * 웹뷰(크로미움)는 창이 가려지면 페이지를 숨김 처리하고 영상을 멈췄다가, 다시 보이면 이어 틂
     * (2026.11 에뮬레이터 검사로 확인: 앱·알림·깨우기 잠금은 정상인데 화면을 끄면 영상만 멈춤)
     */
    var keepAlive: Boolean
        get() = keep
        set(on) {
            if (keep == on) return
            keep = on
            if (!on && realVis != View.VISIBLE) super.onWindowVisibilityChanged(realVis) // 가려진 채 재생을 멈췄으면 원래대로 숨김
        }
    private var keep = false
    private var realVis = View.VISIBLE

    override fun onWindowVisibilityChanged(visibility: Int) {
        realVis = visibility
        if (visibility == View.VISIBLE) keep = false // 다시 보이면 끝 (숨김→보임으로 한 번 더 뒤집지 않게 여기서만 풂)
        super.onWindowVisibilityChanged(if (keep && visibility != View.VISIBLE) View.VISIBLE else visibility)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) onTopOverscroll?.invoke()
    }
}

/** 당겨서 새로 고침 — 페이지 맨 위에서 아래로 당기면 둥근 표시가 내려오고, 충분히 당기면 새로 고침 */
object Pull {
    @SuppressLint("ClickableViewAccessibility")
    fun attach(a: MainActivity, t: Tab, v: WebView, ind: ProgressBar) {
        var y0 = 0f
        var armed = false
        var pulling = false
        (v as? FWebView)?.onTopOverscroll = { if (!armed && a.prefs.pullRefresh) armed = true }
        v.setOnTouchListener { _, ev ->
            if (!a.prefs.pullRefresh || t !== a.active) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = ev.rawY; armed = false; pulling = false }
                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount > 1) { armed = false; pulling = false; reset(ind) }
                    else if (armed && !v.canScrollVertically(-1)) {
                        if (!pulling) { pulling = true; y0 = ev.rawY }
                        val d = (ev.rawY - y0).coerceAtLeast(0f)
                        val max = a.dp(110).toFloat()
                        ind.visibility = View.VISIBLE
                        ind.translationY = minOf(d * 0.5f, max) - a.dp(48)
                        ind.alpha = minOf(1f, d / (max * 1.2f))
                        ind.rotation = d
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (pulling) {
                        val d = ev.rawY - y0
                        if (ev.actionMasked == MotionEvent.ACTION_UP && d > a.dp(150)) {
                            v.reload()
                            ind.animate().translationY(a.dp(8).toFloat()).setDuration(100).withEndAction {
                                ind.postDelayed({ reset(ind) }, 500)
                            }.start()
                        } else reset(ind)
                    }
                    armed = false
                    pulling = false
                }
            }
            false
        }
    }

    private fun reset(ind: ProgressBar) {
        ind.animate().cancel()
        ind.visibility = View.GONE
        ind.translationY = 0f
    }
}
