package com.featherx.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.media.AudioManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 영상 도우미 — 전체 화면 제스처(왼쪽 밝기 · 오른쪽 소리 · 두 번 눌러 10초), 재생 속도, 작은 화면(PiP)
 */
object Video {
    fun wrap(a: MainActivity, v: View): View {
        if (!a.prefs.videoGestures) return FrameLayout(a).apply { addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
        return GestureFrame(a, v)
    }

    fun pipChanged(a: MainActivity, inPip: Boolean) {
        a.bar.view.visibility = if (inPip) View.GONE else View.VISIBLE
    }

    /** 재생 속도 — 지금 영상과 이 페이지에서 새로 재생하는 영상에 */
    fun speedDialog(a: MainActivity, t: Tab) {
        val rates = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f)
        val names = rates.map { if (it == 1f) "보통 (1배)" else "${it}배" }.toTypedArray()
        val cur = rates.indexOfFirst { it == t.rate }
        AlertDialog.Builder(a).setTitle("재생 속도")
            .setSingleChoiceItems(names, cur) { d, i ->
                t.rate = rates[i]
                applyRate(t)
                d.dismiss()
            }.setNegativeButton("닫기", null).show()
    }

    fun applyRate(t: Tab) {
        val r = t.rate
        t.view?.evaluateJavascript(
            "(function(r){window.__fbRate=r;document.querySelectorAll('video,audio').forEach(function(m){m.playbackRate=r;});" +
                "if(!window.__fbRateOn){window.__fbRateOn=1;document.addEventListener('play',function(e){var m=e.target;if(m&&m.playbackRate!==window.__fbRate)m.playbackRate=window.__fbRate;},true);}})($r)",
            null,
        )
    }

    /** 앞뒤로 10초 */
    fun seek(a: MainActivity, sec: Int) {
        a.active?.view?.evaluateJavascript(
            "(function(s){var b=null,ms=document.querySelectorAll('video');for(var i=0;i<ms.length;i++){var m=ms[i];if(!b||(!m.paused&&b.paused)||m.clientWidth>b.clientWidth)b=m;}" +
                "if(b)b.currentTime=Math.max(0,Math.min((b.duration||1e9),b.currentTime+s));})($sec)",
            null,
        )
    }

    @SuppressLint("ViewConstructor")
    private class GestureFrame(private val a: MainActivity, child: View) : FrameLayout(a) {
        private val slop = ViewConfiguration.get(a).scaledTouchSlop
        private val audio = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val hint = TextView(a)
        private var x0 = 0f
        private var y0 = 0f
        private var mode = 0 // 0 없음 · 1 밝기 · 2 소리
        private var startVal = 0f
        private val hideHint = Runnable { hint.visibility = GONE }
        private val taps = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val third = width / 3f
                when {
                    e.x < third -> { seek(a, -10); show("⏪ 10초") }
                    e.x > third * 2 -> { seek(a, 10); show("10초 ⏩") }
                }
                return true
            }
        })

        init {
            addView(child, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            hint.setTextColor(0xFFFFFFFF.toInt())
            hint.textSize = 18f
            hint.setBackgroundColor(0x99000000.toInt())
            hint.setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(10))
            hint.visibility = GONE
            addView(hint, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }

        private fun show(s: String) {
            hint.text = s
            hint.visibility = VISIBLE
            removeCallbacks(hideHint)
            postDelayed(hideHint, 700)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            taps.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = ev.x; y0 = ev.y; mode = 0 }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - y0
                    if (mode == 0 && abs(dy) > slop * 2 && abs(dy) > abs(ev.x - x0) * 2 && y0 > height * 0.12f && y0 < height * 0.88f) {
                        mode = when {
                            x0 < width * 0.4f -> 1
                            x0 > width * 0.6f -> 2
                            else -> 0
                        }
                        startVal = if (mode == 1) brightness() else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        if (mode != 0) { y0 = ev.y; return true }
                    }
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (mode == 0) return super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val frac = (y0 - ev.y) / (height * 0.6f)
                    if (mode == 1) {
                        val b = (startVal + frac).coerceIn(0.02f, 1f)
                        val lp = a.window.attributes
                        lp.screenBrightness = b
                        a.window.attributes = lp
                        show("☀️ ${(b * 100).toInt()}%")
                    } else {
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val v = (startVal + frac * max).toInt().coerceIn(0, max)
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        show("🔊 ${v * 100 / maxOf(1, max)}%")
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
            }
            return true
        }

        private fun brightness(): Float {
            val cur = a.window.attributes.screenBrightness
            if (cur >= 0) return cur
            return try {
                android.provider.Settings.System.getInt(a.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
            } catch (_: Exception) {
                0.5f
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            // 전체 화면을 끝내면 밝기는 시스템 설정대로
            val lp = a.window.attributes
            lp.screenBrightness = -1f
            a.window.attributes = lp
        }
    }
}
