package com.featherx.tube

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player

/**
 * 오토 재생 화면: 차트 순위(멜론·지니·스포티파이)와 한 줄 가사
 * - 가사 끔: 큰 글씨 = 곡, 작은 글씨 = 가수 · 멜론 12위 · 지니 8위 · 스포티파이 15위 (100위 안에 있는 차트만)
 * - 가사 켬: 큰 글씨 = 지금 부르는 가사, 작은 글씨 = 곡 · 가수 · 순위 (전주·간주나 시간 없는 가사면 곡 이름)
 * - 길어서 잘리는 글은 좌우로 왔다 갔다 ([CarSlide])
 * - 오토에 연결돼 있고 노래일 때만 일함 (라디오는 방송 정보 그대로)
 */
object CarNow {
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var id: String? = null
    private var gen = 0
    private var ranks = ""
    private var lines: List<Lyrics.Line>? = null
    private var asked = false
    private var note: String? = null
    private val tick = Runnable { draw() }

    fun init(c: Context) {
        if (app != null) return
        app = c.applicationContext
        Lyrics.init(c.applicationContext)
        CarState.listeners += { main.post { refresh() } }
        Mq.listeners += { refresh() }
        refresh()
    }

    /** '가사' 버튼 */
    fun toggle() {
        Prefs.mCarLyrics = !Prefs.mCarLyrics
        PlayLog.add(if (Prefs.mCarLyrics) "오토 가사 켬" else "오토 가사 끔")
        note = null
        refresh()
    }

    private fun refresh() {
        val v = Mq.current()
        if (!CarState.connected || v == null || Radio.isRadio(v) || Resolve.pending(v)) {
            id = null
            gen++
            main.removeCallbacks(tick)
            CarSlide.set(null, null, "", "")
            return
        }
        if (id != v.id) {
            id = v.id
            gen++
            ranks = ""
            lines = null
            asked = false
            note = null
            val g = gen
            val kids = Prefs.mKids
            Yt.io.execute {
                val r = try { ranksOf(v, kids) } catch (_: Throwable) { "" }
                main.post {
                    if (g != gen) return@post
                    ranks = r
                    PlayLog.add("오토 순위: ${v.title.take(24)} → ${r.ifEmpty { "100위 밖" }}")
                    draw()
                }
            }
        }
        if (Prefs.mCarLyrics && !asked) {
            asked = true
            val g = gen
            val dur = (Hub.peek()?.duration?.takeIf { it > 0 && Hub.peek()?.currentMediaItem?.mediaId == v.id } ?: 0L) / 1000
            Yt.io.execute {
                val r = try { Lyrics.get(v, if (dur > 0) dur else v.duration) } catch (_: Throwable) { null }
                val l = r?.takeIf { it.synced }?.lines?.takeIf { x -> x.any { it.text.isNotBlank() } }
                main.post {
                    if (g != gen) return@post
                    lines = l
                    PlayLog.add("오토 가사: ${v.title.take(24)} → ${if (l == null) "시간 맞춘 가사 없음" else "${r?.source} ${l.size}줄"}")
                    if (l == null) {
                        note = "이 곡은 시간에 맞춘 가사가 없어요"
                        main.postDelayed({
                            if (g == gen) {
                                note = null
                                draw()
                            }
                        }, 6_000)
                    }
                    draw()
                }
            }
        }
        draw()
    }

    private fun draw() {
        main.removeCallbacks(tick)
        val v = Mq.current() ?: return
        if (id == null || v.id != id) return
        val info = listOf(v.channel, ranks).filter { it.isNotEmpty() }.joinToString(" · ")
        val l = lines
        if (!Prefs.mCarLyrics || l == null) {
            CarSlide.set(v.id, null, v.title, note?.takeIf { Prefs.mCarLyrics } ?: info)
            return
        }
        val pl = Hub.peek()
        if (pl == null || pl.currentMediaItem?.mediaId != v.id) {
            CarSlide.set(v.id, null, v.title, info)
            return
        }
        // 화면에 뜨는 데 걸리는 만큼 조금 먼저
        val at = pl.currentPosition + LEAD
        val i = l.indexOfLast { it.ms <= at }
        val text = l.getOrNull(i)?.text?.trim().orEmpty()
            .takeIf { t -> t.any { it.isLetterOrDigit() } }.orEmpty() // 간주 표시('♪')만 있는 줄은 빈 줄로
        if (text.isEmpty()) CarSlide.set(v.id, null, v.title, info)
        else CarSlide.set(v.id, "♪ $text", v.title, "${v.title} · $info")
        // 다음 줄이 나올 때 다시 (위치를 옮길 수 있어 길어도 1초마다)
        if (pl.isPlaying || pl.playbackState == Player.STATE_BUFFERING) {
            val next = l.getOrNull(i + 1)?.ms
            main.postDelayed(tick, if (next == null) 1000L else (next - at).coerceIn(60L, 1000L))
        } else if (pl.playWhenReady) main.postDelayed(tick, 1000L)
    }

    /** 바탕에서: 지금 곡의 차트 순위 (고른 세 차트, 설정에 맞춰 새로 받은 것) */
    private fun ranksOf(v: Vid, kids: Boolean): String {
        val (t, a) = Lyrics.names(v)
        val kinds = if (kids) listOf("kmelon" to "멜론 동요", "kgenie" to "지니 동요") else listOf("melon" to "멜론", "genie" to "지니", "spotify" to "스포티파이")
        fun find(l: List<Charts.Entry>): Charts.Entry? =
            l.getOrNull(Match.pick(t, a, -1, l.map { Match.Cand(it.v.title, it.v.channel, -1) }, false).index)
        // 제목이 영어로 적힌 차트는 종합 차트가 이미 묶어 둔 것으로
        val all = if (kids) null else find(Charts.cached("all"))
        return kinds.mapNotNull { (k, name) ->
            val r = find(Charts.get(k))?.rank ?: all?.ranks?.get(k) ?: return@mapNotNull null
            "$name ${r}위"
        }.joinToString(" · ")
    }

    private const val LEAD = 400L
}
