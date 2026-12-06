package com.featherx.tube

import android.graphics.Color
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as SysSettings
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 플레이어 손동작 (유튜브·MX 플레이어처럼)
 * - 오른쪽 두 번 탭: 10초 앞으로 / 왼쪽 두 번 탭: 10초 뒤로 (이어서 탭하면 10초씩 더)
 * - 왼쪽 위아래로 밀기: 화면 밝기 / 오른쪽 위아래로 밀기: 소리 크기
 * - 그 밖의 탭·가로 밀기(진행 막대)는 플레이어에 그대로 넘김
 * 플레이어 위에 덮는 투명한 층 — 아래쪽 진행 막대 자리와 맨 위 알림창 자리는 손동작을 받지 않음
 */
class PlayerGestures(private val a: MainActivity, private val pv: PlayerView) : FrameLayout(a) {
    private enum class G { PASS, EAT, BRIGHT, VOLUME, HOLD }

    /** 화면 잠금: 모든 손동작을 막고, 탭하면 잠금 표시만 (Watch가 처리) */
    var locked = false
    var onLockedTap: (() -> Unit)? = null
    private var holdPrev = 1f

    private var g = G.PASS
    private var downX = 0f
    private var downY = 0f
    private var startVal = 0f
    private var lastSeekAt = 0L
    private var lastSide = 0
    private var seekSum = 0
    private var tapSeek = false
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private val am = a.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    // 가운데 위 표시창 (☀️ 밝기 / 🔊 소리)
    private val hud = Ui.lin(a, false, Gravity.CENTER_VERTICAL)
    private val hudEmoji = Ui.emo(a, "☀️", 16f)
    private val hudFill = View(a)
    private val hudText = Ui.tv(a, "", 13f, Color.WHITE, Ui.semi(a))

    // 좌우 '10초' 거품
    private val leftBubble = bubble(true)
    private val rightBubble = bubble(false)

    private val detector = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (tapSeek) return true // 이어 탭은 손을 뗄 때 한 번만 넘김
            if (!inZone(e.y) || g != G.PASS) return false
            g = G.EAT
            seek(if (e.x < width / 2f) -1 else 1, fresh = true)
            return true
        }

        // 길게 누르는 동안 빠르게 (유튜브처럼, 배속은 설정에서)
        override fun onLongPress(e: MotionEvent) {
            if (g != G.PASS || !inZone(e.y)) return
            val p = Hub.peek() ?: return
            if (!p.isPlaying || p.isCurrentMediaItemLive) return
            cancelPlayer(e)
            g = G.HOLD
            holdPrev = p.playbackParameters.speed
            p.setPlaybackSpeed(Prefs.holdSpeed)
            pv.hideController()
            main.removeCallbacksAndMessages(null)
            hud.animate().cancel()
            hudEmoji.text = "⏩"
            hudText.text = "${fmtSpeed(Prefs.holdSpeed)}배속"
            (hudFill.parent as? View)?.visibility = View.GONE
            hud.alpha = 1f
            hud.visibility = View.VISIBLE
        }
    })

    private fun fmtSpeed(f: Float): String = if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()

    private fun endHold() {
        Hub.peek()?.setPlaybackSpeed(holdPrev)
        g = G.PASS
        hud.animate().alpha(0f).setDuration(150).withEndAction {
            hud.visibility = View.GONE
            (hudFill.parent as? View)?.visibility = View.VISIBLE
        }.start()
    }

    // 두 손가락 벌리기: 화면에 꽉 채우기 / 오므리기: 원래 크기 (유튜브 전체 화면처럼)
    private var scale = 1f
    private val scaler = ScaleGestureDetector(a, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scale = 1f
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scale *= detector.scaleFactor
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            val zoom = when {
                scale > 1.08f -> true
                scale < 0.92f -> false
                else -> return
            }
            val mode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            if (pv.resizeMode == mode) return
            pv.resizeMode = mode
            a.snack(if (zoom) "화면에 꽉 채워요" else "원래 크기로 봐요", if (zoom) "🔍" else "🖼️")
        }
    })

    init {
        hud.visibility = View.GONE
        hud.background = Ui.rect(0xB3000000.toInt(), Ui.dp(a, 20).toFloat())
        hud.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 8))
        hud.addView(hudEmoji)
        val track = FrameLayout(a).apply { background = Ui.rect(0x55FFFFFF, Ui.dp(a, 2).toFloat()) }
        hudFill.background = Ui.rect(Color.WHITE, Ui.dp(a, 2).toFloat())
        track.addView(hudFill, Ui.flp(0, -1))
        hud.addView(track, Ui.lp(Ui.dp(a, 96), Ui.dp(a, 4)).apply { setMargins(Ui.dp(a, 10), 0, Ui.dp(a, 10), 0) })
        hud.addView(hudText, Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 2) })
        addView(hud, Ui.flp(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = Ui.dp(a, 18) })
        addView(leftBubble, Ui.flp(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = Ui.dp(a, 28) })
        addView(rightBubble, Ui.flp(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = Ui.dp(a, 28) })
    }

    private fun bubble(left: Boolean): LinearLayout = Ui.lin(a, true, Gravity.CENTER).apply {
        visibility = View.GONE
        background = Ui.oval(0x40FFFFFF)
        setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14))
        addView(Ui.emo(a, if (left) "⏪" else "⏩", 22f))
        addView(Ui.tv(a, "10초", 13f, Color.WHITE, Ui.semi(a)).apply { tag = "t"; setPadding(0, Ui.dp(a, 4), 0, 0) })
    }

    /** 진행 막대(아래 64dp)와 알림창 당기는 자리(위 24dp)는 손동작 제외 */
    private fun inZone(y: Float) = y > Ui.dp(a, 24) && y < height - Ui.dp(a, 64)

    private fun forward(e: MotionEvent) {
        pv.dispatchTouchEvent(e)
    }

    private fun cancelPlayer(e: MotionEvent) {
        val c = MotionEvent.obtain(e)
        c.action = MotionEvent.ACTION_CANCEL
        pv.dispatchTouchEvent(c)
        c.recycle()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // 화면 잠금: 아무것도 안 하고, 손을 떼면 잠금 표시
        if (locked) {
            if (e.actionMasked == MotionEvent.ACTION_UP) onLockedTap?.invoke()
            return true
        }
        scaler.onTouchEvent(e)
        // 두 번째 손가락이 닿으면 다른 손동작은 멈추고 확대·축소만
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            detector.onTouchEvent(e)
            if (g == G.PASS) cancelPlayer(e)
            if (g == G.BRIGHT || g == G.VOLUME) end()
            if (g == G.HOLD) endHold()
            g = G.EAT
            tapSeek = false
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (g == G.HOLD) endHold()
                downX = e.x
                downY = e.y
                g = G.PASS
                tapSeek = false
                // 방금 두 번 탭으로 넘긴 쪽을 또 탭하면 10초 더 (유튜브처럼)
                val side = if (e.x < width / 2f) -1 else 1
                if (SystemClock.uptimeMillis() - lastSeekAt < 700 && side == lastSide && inZone(e.y)) {
                    g = G.EAT
                    tapSeek = true
                }
            }
            MotionEvent.ACTION_MOVE -> if (g == G.PASS && inZone(downY)) {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) {
                    cancelPlayer(e)
                    g = if (downX < width / 2f) G.BRIGHT else G.VOLUME
                    begin()
                }
            }
        }
        detector.onTouchEvent(e)
        when (g) {
            G.PASS -> forward(e)
            G.EAT -> if (e.actionMasked == MotionEvent.ACTION_UP && tapSeek) {
                tapSeek = false
                seek(lastSide, fresh = false)
            }
            G.BRIGHT, G.VOLUME -> {
                if (e.actionMasked == MotionEvent.ACTION_MOVE) adjust(e)
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) end()
            }
            G.HOLD -> if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) endHold()
        }
        return true
    }

    // ── 10초 넘기기 ──
    private fun seek(side: Int, fresh: Boolean) {
        val p = Hub.peek() ?: return
        val now = SystemClock.uptimeMillis()
        seekSum = if (!fresh || (now - lastSeekAt < 700 && side == lastSide)) seekSum + 10 else 10
        lastSeekAt = now
        lastSide = side
        val dur = p.duration
        var to = p.currentPosition + side * 10_000L
        if (to < 0) to = 0
        if (dur > 0 && to > dur - 500) to = dur - 500
        p.seekTo(to)
        pv.hideController()
        val b = if (side < 0) leftBubble else rightBubble
        (if (side < 0) rightBubble else leftBubble).visibility = View.GONE
        b.findViewWithTag<TextView>("t")?.text = "${seekSum}초"
        b.animate().cancel()
        b.alpha = 1f
        b.visibility = View.VISIBLE
        b.animate().alpha(0f).setStartDelay(550).setDuration(200).withEndAction { b.visibility = View.GONE }.start()
    }

    // ── 밝기·소리 ──
    private fun begin() {
        if (g == G.BRIGHT) {
            val cur = a.window.attributes.screenBrightness
            startVal = if (cur >= 0f) cur else try {
                SysSettings.System.getInt(a.contentResolver, SysSettings.System.SCREEN_BRIGHTNESS) / 255f
            } catch (_: Exception) {
                0.5f
            }
        } else {
            startVal = (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat()
        }
        main.removeCallbacksAndMessages(null)
        hud.animate().cancel()
        hud.alpha = 1f
        hud.visibility = View.VISIBLE
        adjust(null)
    }

    private fun adjust(e: MotionEvent?) {
        val frac = if (e == null) 0f else -(e.y - downY) / (height * 0.85f)
        if (g == G.BRIGHT) {
            val v = (startVal + frac).coerceIn(0.02f, 1f)
            val lp = a.window.attributes
            lp.screenBrightness = v
            a.window.attributes = lp
            show("☀️", v)
        } else {
            val m = am ?: return
            val max = m.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val v = (startVal + frac * max).roundToInt().coerceIn(0, max)
            if (v != m.getStreamVolume(AudioManager.STREAM_MUSIC)) m.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
            show(if (v == 0) "🔇" else "🔊", v.toFloat() / max)
        }
    }

    private fun show(emoji: String, f: Float) {
        hudEmoji.text = emoji
        hudText.text = "${(f * 100).roundToInt()}%"
        val track = hudFill.parent as? View ?: return
        val lp = hudFill.layoutParams
        lp.width = (track.width * f).roundToInt().coerceAtLeast(0)
        hudFill.layoutParams = lp
    }

    private fun end() {
        g = G.PASS
        main.postDelayed({ hud.animate().alpha(0f).setDuration(200).withEndAction { hud.visibility = View.GONE }.start() }, 500)
    }

    /** 영상 화면을 닫으면 밝기를 폰 설정대로 */
    fun resetBrightness() {
        val lp = a.window.attributes
        if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            a.window.attributes = lp
        }
    }
}
