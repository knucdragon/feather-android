package com.featherx.tube

import android.graphics.Paint
import android.os.Handler
import android.os.Looper

/**
 * 오토 재생 화면에서 잘리는 긴 글을 왼쪽 끝 ↔ 오른쪽 끝으로 왔다 갔다 (깃털뮤직)
 * - 오토엔 글자를 움직이는 기능이 없어, 보여 줄 부분을 한 글자씩 옮겨 [CarText]에 넣음
 * - 양 끝에서는 잠깐 멈춰 읽을 시간을 줌. 화면에 다 들어가는 글은 그대로 둠 (타이머도 안 돎)
 * - 오토 글자는 폰 글꼴로 그려지므로 같은 글꼴로 너비를 잼
 */
object CarSlide {
    /** 한 줄 (큰 글씨·작은 글씨 따로) */
    private class Line(val room: Float, val holdStart: Int, val holdEnd: Int) {
        private var text: String? = null
        private var stops = intArrayOf(0)
        private var at = 0
        private var dir = 1
        private var wait = 0

        val moving get() = stops.size > 1

        fun put(s: String?) {
            if (s == text) return
            text = s
            stops = if (s == null) intArrayOf(0) else stopsOf(s)
            at = 0
            dir = 1
            wait = holdStart
        }

        /** 왼쪽 끝이 될 수 있는 자리들: 처음 ~ 나머지가 다 들어가는 첫 자리 */
        private fun stopsOf(s: String): IntArray {
            val max = room * unit()
            val out = ArrayList<Int>()
            var i = 0
            while (i < s.length) {
                if (i == 0 || !s[i].isWhitespace()) {
                    out.add(i)
                    if (paint.measureText(s, i, s.length) <= max) break
                }
                i = s.offsetByCodePoints(i, 1)
            }
            return out.toIntArray()
        }

        fun step() {
            if (!moving) return
            if (wait > 0) {
                wait--
                return
            }
            at += dir
            if (at >= stops.size - 1) {
                at = stops.size - 1
                dir = -1
                wait = holdEnd
            } else if (at <= 0) {
                at = 0
                dir = 1
                wait = holdStart
            }
        }

        fun shown(): String? {
            val s = text ?: return null
            if (!moving) return s
            val from = stops[at]
            val n = paint.breakText(s, from, s.length, true, room * unit(), null)
            return s.substring(from, (from + n).coerceAtMost(s.length)).trimEnd()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val paint = Paint().apply { textSize = 100f }
    private const val STEP = 500L

    /** 한글 한 글자 너비 (폰 글꼴 기준) */
    private fun unit() = paint.measureText("브라운아이드걸스") / 8f

    // 들어가는 글자 수는 플레오스 차의 오토 화면 사진에서 잰 것(큰 글씨 약 22자·작은 글씨 약 33자)보다 조금 좁게
    private val big = Line(21f, 2, 3)
    private val small = Line(31f, 6, 5)
    private var id: String? = null
    private var own: String? = null
    private var running = false
    private val tick = object : Runnable {
        override fun run() {
            running = false
            if (id == null) return
            big.step()
            small.step()
            push()
            keep()
        }
    }

    /** [title]이 null이면 곡 제목([own]) 그대로 — 그것도 길면 움직임 */
    fun set(vid: String?, title: String?, songTitle: String, sub: String) {
        if (vid == null) {
            id = null
            stop()
            CarText.set(null, null, null)
            return
        }
        if (vid != id) {
            big.put(null)
            small.put(null)
        }
        id = vid
        own = songTitle
        big.put(title ?: songTitle)
        small.put(sub)
        push()
        keep()
    }

    private fun push() {
        val t = big.shown()
        CarText.set(id, if (t == own) null else t, small.shown())
    }

    /** 긴 글이 있고 재생 중일 때만 돎 (멈추면 그 자리에 서 있음) */
    private fun keep() {
        val go = (big.moving || small.moving) && Hub.peek()?.playWhenReady == true
        if (go && !running) {
            running = true
            main.postDelayed(tick, STEP)
        } else if (!go) stop()
    }

    private fun stop() {
        running = false
        main.removeCallbacks(tick)
    }
}
