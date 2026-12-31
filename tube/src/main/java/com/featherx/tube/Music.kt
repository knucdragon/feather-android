package com.featherx.tube

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject

/**
 * 깃털뮤직 재생 순서
 * - 플레이어에는 지금 곡과 다음 곡만 넣음 (재생 주소는 차례가 오면 풂 → 목록이 길어도 가볍고 빨리 시작)
 *   다음 곡은 지금 곡이 재생 준비를 마친 뒤에 붙임 (시작을 늦추지 않게), 곡 사이는 끊김 없이 넘어감
 * - 셔플: 지금 곡은 그대로 두고 나머지를 섞음, 끄면 원래 순서의 그 자리로
 * - 반복: 안 함 → 전체 → 한 곡
 * - 이어 듣기: 목록이 끝나 가면 마지막 곡과 비슷한 곡을 붙여 계속 (끌 수 있음)
 * - 믹스: 곡 하나로 비슷한 곡 목록을 바로 만듦 (멜론 믹스업처럼)
 * - 차트·AI 추천 곡('?노래 가수')은 틀 차례가 오면 유튜브 뮤직에서 찾아 넣음
 * - 구간 반복(A~B), 곡 사이 부드럽게(페이드), 30초 넘게 들은 곡은 들은 기록에
 * 플레이어·화면 스레드에서만 씀
 */
object Mq {
    /** 플레이어 항목에 붙이는 표 (재생 순서에서 몇 번째인지) */
    private class Slot(val p: Int)

    /** 담긴 곡 (원래 순서) */
    private val songs = ArrayList<Vid>()
    /** 재생 순서 → songs 위치 */
    private var order = IntArray(0)
    /** 재생 순서에서 지금 곡 위치 (-1 = 없음) */
    var pos = -1
        private set
    var shuffle = false
        private set
    /** 0 반복 안 함 · 1 전체 반복 · 2 한 곡 반복 */
    var repeat = 0
        private set
    /** 앱을 다시 열었을 때 이어 들을 위치 (아직 플레이어에 넣지 않은 경우) */
    private var savedMs = 0L
    /** 지금 재생 목록을 어디서 틀었는지 (같은 목록에서 곡을 누르면 섞인 순서를 그대로 두려고) */
    var source: String? = null
        private set
    /** 재생 목록을 새로 틀 때마다 +1 (늦게 온 결과가 새 목록을 흩뜨리지 않게) */
    private var gen = 0

    val listeners = ArrayList<() -> Unit>()
    /** 화면에 짧게 알릴 말 (곡을 넘겼을 때 등) — 진단 기록에도 남김 */
    var notice: ((String) -> Unit)? = null
        get() = { m: String -> PlayLog.add("알림: $m"); field?.invoke(m) }
    /** 잇달아 재생하지 못한 곡 수 (세 곡째면 멈추고 알림) */
    private var fails = 0
    private val main = Handler(Looper.getMainLooper())
    private var hooked: ExoPlayer? = null
    private lateinit var app: Context
    private var restored = false

    fun init(c: Context) {
        app = c.applicationContext
        Plays.init(app)
        Resolve.init(app)
        restore()
    }

    // ── 지금 상태 ──
    fun current(): Vid? = order.getOrNull(pos)?.let { songs.getOrNull(it) }
    fun size(): Int = order.size
    fun isEmpty(): Boolean = order.isEmpty()

    /** 다음 곡들 (재생 순서 위치, 곡) */
    fun upNext(): List<Pair<Int, Vid>> = if (pos < 0) emptyList() else (pos + 1 until order.size).map { it to songs[order[it]] }

    /** 지금 곡 앞에 들은 곡들 */
    fun played(): List<Pair<Int, Vid>> = if (pos <= 0) emptyList() else (0 until pos).map { it to songs[order[it]] }

    // ── 시작 ──
    /**
     * 목록을 새로 틀기
     * @param idx 처음 틀 곡 (songs 위치, 셔플이면 무작위로 하려면 -1)
     * @param shuffleOn null = 지금 셔플 설정 그대로
     */
    fun start(list: List<Vid>, idx: Int, shuffleOn: Boolean? = null, startMs: Long = 0, src: String? = null) {
        if (list.isEmpty()) return
        gen++
        source = src
        songs.clear()
        songs.addAll(list.take(1000))
        if (shuffleOn != null) setShuffleFlag(shuffleOn)
        val first = if (idx in songs.indices) idx else if (shuffle) songs.indices.random() else 0
        // 라디오 방송 목록은 섞지 않음 (⏮⏭로 이웃 방송)
        order = if (shuffle && !Radio.isRadio(songs[first])) shuffled(first) else IntArray(songs.size) { it }
        radioFor = null
        playAt(order.indexOf(first), startMs)
    }

    /** 오토·블루투스에서 고른 목록: 순서만 정하고 플레이어에 넣을 첫 항목을 돌려줌 (넣는 건 재생 세션이) */
    fun prepare(list: List<Vid>, idx: Int): List<MediaItem> {
        if (list.isEmpty()) return emptyList()
        gen++
        source = null
        songs.clear()
        songs.addAll(list.take(1000))
        val first = idx.coerceIn(0, songs.size - 1)
        order = if (shuffle && !Radio.isRadio(songs[first])) shuffled(first) else IntArray(songs.size) { it }
        pos = order.indexOf(first)
        radioFor = null
        savedMs = 0
        Hub.manualHeight = 0
        changed()
        main.post { maybeRadio() }
        return listOf(slot(pos))
    }

    /** 재생 순서 p번째 곡부터 */
    fun playAt(p: Int, startMs: Long = 0, play: Boolean = true) {
        if (p !in order.indices) return
        if (pendingSkip != null && pendingSkip != p) main.removeCallbacks(skipRun)
        pendingSkip = null
        pos = p
        savedMs = 0
        if (abFor != null) setAb(-1, -1)
        val si = order[p]
        // 차트·AI 추천 곡: 유튜브 뮤직에서 찾은 뒤에 틂
        if (Resolve.pending(songs[si])) {
            val g = gen
            hooked?.let {
                it.stop()
                it.clearMediaItems()
            }
            changed()
            resolveAt(si) { ok ->
                if (g != gen || pos != p) return@resolveAt
                if (ok) {
                    playAt(p, startMs, play)
                } else {
                    val n = nextPos()
                    if (n != null && fails < 5) {
                        fails++
                        notice?.invoke("유튜브에서 이 곡을 찾지 못해 다음 곡으로 넘겼어요")
                        playAt(n)
                    } else {
                        notice?.invoke("유튜브에서 이 곡을 찾지 못했어요")
                    }
                }
            }
            return
        }
        val pl = Hub.player(app)
        Hub.manualHeight = 0
        // 실시간 라디오: 늘 지금 방송(실시간 위치)부터, 한 곡 반복 없음
        val live = Radio.isRadio(songs[si])
        pl.repeatMode = if (repeat == 2 && !live) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        pl.setMediaItems(listOf(slot(pos)), 0, if (startMs > 0 && !live) startMs else C.TIME_UNSET)
        pl.prepare()
        if (play) pl.play()
        changed()
        maybeRadio()
    }

    /** ▶: 멈춰 있으면 이어서, 앱을 다시 열어 플레이어가 비어 있으면 마지막 곡을 그 자리부터 */
    fun play() {
        pendingSkip?.let {
            main.removeCallbacks(skipRun)
            playAt(it)
            return
        }
        val pl = Hub.player(app)
        if (pl.mediaItemCount == 0 || pl.currentMediaItem?.localConfiguration?.tag !is Slot) {
            if (pos in order.indices) playAt(pos, savedMs)
            return
        }
        if (pl.playbackState == Player.STATE_ENDED) {
            val n = nextPos()
            if (n != null) playAt(n) else pl.seekTo(0)
        } else if (pl.playbackState == Player.STATE_IDLE) {
            pl.prepare()
        }
        catchUp(pl)
        pl.play()
    }

    // ── 실시간 라디오: 오래 멈췄다가 다시 들으면 지금 방송으로 ──
    private var liveStopAt = 0L

    /** 15초 넘게 멈춰 있었으면 실시간 위치로 (잠깐 멈춘 건 그 자리부터) */
    fun catchUp(pl: Player) {
        if (!Radio.isRadio(pl.currentMediaItem?.mediaId) || pl.isPlaying) return
        val stopped = liveStopAt
        if (stopped > 0 && android.os.SystemClock.elapsedRealtime() - stopped > 15_000) pl.seekToDefaultPosition()
    }

    fun toggle() {
        val pl = Hub.peek()
        if (pl != null && (pl.isPlaying || (pl.playWhenReady && pl.playbackState == Player.STATE_BUFFERING))) pl.pause() else play()
    }

    // ── 넘기기 ──
    private var wantNext = false

    fun next() {
        val n = nextPos()
        if (n == null) {
            // 비슷한 곡을 받는 중이면 받는 대로 넘어감
            if (radioBusy) wantNext = true
            return
        }
        val pl = Hub.peek()
        if (pl != null) {
            val i = pl.currentMediaItemIndex
            val after = if (i >= 0 && i + 1 < pl.mediaItemCount) pl.getMediaItemAt(i + 1) else null
            // 미리 받아 둔 다음 곡이면 그대로 넘김 (바로 나옴)
            if (after != null && (after.localConfiguration?.tag as? Slot)?.p == n && after.mediaId == songAt(n)?.id && pendingSkip == null) {
                lastSkip = android.os.SystemClock.uptimeMillis()
                pl.seekToNextMediaItem()
                pl.play()
                return
            }
        }
        skipTo(n)
    }

    // ── 빠르게 여러 번 넘길 때: 화면은 바로 바꾸고, 멈춘 곡만 받음 (지나친 곡 주소를 받느라 느려지지 않게) ──
    private var lastSkip = 0L
    private var pendingSkip: Int? = null
    private val skipRun = Runnable {
        val p = pendingSkip ?: return@Runnable
        pendingSkip = null
        playAt(p)
    }

    private fun skipTo(p: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        val rapid = now - lastSkip < 700 || pendingSkip != null
        lastSkip = now
        main.removeCallbacks(skipRun)
        if (!rapid) {
            pendingSkip = null
            playAt(p)
            return
        }
        // 지금 소리는 멈추고 곡 정보만 바꿔 보여 줌 → 0.35초 동안 더 안 넘기면 그 곡을 받음
        Hub.peek()?.pause()
        pos = p
        savedMs = 0
        pendingSkip = p
        changed()
        main.postDelayed(skipRun, 350)
    }

    /** 3초 넘게 들었으면 처음으로, 아니면 앞 곡 */
    fun prev() {
        val pl = Hub.peek()
        // 라디오는 처음으로 돌아갈 게 없으니 늘 앞 방송 (첫 방송이면 맨 끝 방송)
        val live = Radio.isRadio(current())
        if (!live && pl != null && pl.mediaItemCount > 0 && pl.currentPosition > 3000) {
            pl.seekTo(0)
            return
        }
        when {
            pos > 0 -> skipTo(pos - 1)
            (repeat == 1 || live) && order.isNotEmpty() -> skipTo(order.size - 1)
            else -> pl?.seekTo(0)
        }
    }

    // ── 셔플·반복 ──
    private fun setShuffleFlag(on: Boolean) {
        shuffle = on
        Prefs.mShuffle = on
    }

    fun setShuffle(on: Boolean) {
        if (on == shuffle) return
        setShuffleFlag(on)
        // 라디오 방송 목록은 순서를 그대로 (설정만 기억)
        if (Radio.isRadio(current())) {
            changed()
            return
        }
        val cur = order.getOrNull(pos)
        order = if (on) shuffled(cur) else IntArray(songs.size) { it }
        pos = if (cur == null) (if (order.isEmpty()) -1 else 0) else order.indexOf(cur)
        syncNext()
        changed()
    }

    fun cycleRepeat() = setRepeat((repeat + 1) % 3)

    fun setRepeat(r: Int) {
        repeat = r.coerceIn(0, 2)
        Prefs.mRepeat = repeat
        Hub.peek()?.repeatMode = if (repeat == 2 && !Radio.isRadio(current())) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        syncNext()
        changed()
        maybeRadio()
    }

    /**
     * 지금 곡을 맨 앞에, 나머지는 섞음
     * 덜 반복되는 셔플(기본): 최근에 들은 곡일수록 뒤로, 같은 가수가 잇달아 나오지 않게
     */
    private fun shuffled(first: Int?): IntArray {
        val rest = songs.indices.filter { it != first }
        if (!Prefs.mFresh) return (listOfNotNull(first) + rest.shuffled()).toIntArray()
        val recent = HashMap<String, Int>()
        Prefs.history().take(80).forEachIndexed { i, v -> if (!recent.containsKey(v.id)) recent[v.id] = i }
        val rnd = java.util.Random()
        val mixed = rest.map { i ->
            val r = recent[songs[i].id]
            i to rnd.nextDouble() + (if (r != null) 0.25 + 0.6 * (1 - r / 80.0) else 0.0)
        }.sortedBy { it.second }.map { it.first }.toMutableList()
        // 같은 가수가 붙어 있으면 뒤쪽의 다른 가수 곡과 자리를 바꿈
        for (k in 1 until mixed.size) {
            val prev = songs[mixed[k - 1]].channel
            if (prev.isNotEmpty() && songs[mixed[k]].channel == prev) {
                val j = (k + 1 until mixed.size).firstOrNull { songs[mixed[it]].channel != prev } ?: continue
                val t = mixed[k]
                mixed[k] = mixed[j]
                mixed[j] = t
            }
        }
        return (listOfNotNull(first) + mixed).toIntArray()
    }

    /**
     * 목록에서 곡을 누름: 같은 목록을 셔플로 듣는 중이면 섞인 순서는 그대로 두고 그 곡만 바로 (스포티파이처럼)
     * 아니면 그 목록을 그 곡부터 새로
     */
    fun tapIn(list: List<Vid>, idx: Int, src: String) {
        val id = list.getOrNull(idx)?.id ?: return
        if (shuffle && source == src && pos >= 0 && order.isNotEmpty()) {
            if (current()?.id == id) {
                play()
                return
            }
            val p = order.indices.firstOrNull { it != pos && songs[order[it]].id == id }
            if (p != null) {
                val o = order.toMutableList()
                val si = o.removeAt(p)
                if (p < pos) pos--
                o.add(pos + 1, si)
                order = o.toIntArray()
                syncNext()
                next()
                return
            }
        }
        start(list, idx, src = src)
    }

    /** 곡 하나로 믹스: 그 곡부터, 비슷한 곡을 바로 이어 붙임 */
    fun mix(v: Vid) {
        start(listOf(Resolve.known(v) ?: v), 0, shuffleOn = false, src = "mix")
        maybeRadio(force = true)
    }

    // ── 곡 넣기·빼기 ──
    /** 바로 다음에 듣기 */
    fun playNext(v: Vid) {
        if (order.isEmpty()) {
            start(listOf(v), 0)
            return
        }
        songs.add(v)
        val o = order.toMutableList()
        o.add(pos + 1, songs.size - 1)
        order = o.toIntArray()
        syncNext()
        changed()
    }

    // ── 좋아요·싫어요 (폰·오토 재생 화면 버튼) ──
    /** 좋아요한 곡이 지금 곡이면 비슷한 곡 세 곡을 바로 뒤에 (이미 담긴 곡·싫어요 한 곡은 빼고) */
    fun curate(v: Vid) {
        val cur = current() ?: return
        if (cur.id != v.id || Radio.isRadio(cur)) return
        val g = gen
        val exclude = HashSet<String>().apply { songs.forEach { add(it.id); add(Match.norm(it.title)) } }
        Yt.io.execute {
            val l = try { Taste.similar(v, exclude) } catch (_: Throwable) { emptyList() }
            main.post {
                if (g != gen || l.isEmpty() || current()?.id != v.id) return@post
                val o = order.toMutableList()
                l.forEachIndexed { k, s ->
                    songs.add(s)
                    o.add(pos + 1 + k, songs.size - 1)
                }
                order = o.toIntArray()
                PlayLog.add("좋아요 → 비슷한 곡 ${l.size}곡 다음에: " + l.joinToString(" · ") { it.title.take(20) })
                syncNext()
                changed()
            }
        }
    }

    /** 싫어요: 기록하고, 앞으로 나올 곡 중 싫어요 한 곡·추천에서 뺀 가수 곡은 빼고, 지금 곡이면 넘김 */
    fun dislike(v: Vid) {
        Taste.dislike(v)
        if (pos >= 0) {
            val keep = order.filterIndexed { i, si -> i <= pos || Taste.ok(songs[si]) }
            if (keep.size != order.size) {
                order = keep.toIntArray()
                syncNext()
            }
        }
        changed()
        if (current()?.id != v.id) return
        if (nextPos() != null) {
            next()
        } else {
            // 다음 곡이 없으면 비슷한 곡을 받아 넘기고, 받을 수 없으면 멈춤
            wantNext = true
            maybeRadio(force = true)
            if (!radioBusy) {
                wantNext = false
                Hub.peek()?.pause()
            }
        }
    }

    /** 재생 목록 끝에 */
    fun add(v: Vid) {
        if (order.isEmpty()) {
            start(listOf(v), 0)
            return
        }
        songs.add(v)
        order += songs.size - 1
        syncNext()
        changed()
    }

    /** 재생 순서 p번째 곡 빼기 (지금 곡은 못 뺌) */
    fun removeAt(p: Int) {
        if (p !in order.indices || p == pos) return
        val si = order[p]
        songs.removeAt(si)
        order = order.filterIndexed { i, _ -> i != p }.map { if (it > si) it - 1 else it }.toIntArray()
        if (p < pos) pos--
        syncNext()
        changed()
    }

    /** 다음 곡 순서 바꾸기 (재생 순서 위치 from → to, 둘 다 지금 곡 뒤) */
    fun move(from: Int, to: Int) {
        if (from == to || from <= pos || to <= pos || from !in order.indices || to !in order.indices) return
        val o = order.toMutableList()
        val si = o.removeAt(from)
        o.add(to, si)
        order = o.toIntArray()
        syncNext()
        changed()
    }

    /** 다음 곡 목록에서 고른 곡으로 */
    fun jump(p: Int) {
        if (p == pos) return
        if (p == nextPos()) next() else playAt(p)
    }

    fun clear() {
        gen++
        source = null
        songs.clear()
        order = IntArray(0)
        pos = -1
        savedMs = 0
        Hub.stop()
        changed()
    }

    // ── 이어 듣기 (비슷한 곡) ──
    /** 키즈 모드: 이어 들을 곡을 여기서만 (동요) — null을 돌려주면 보통 이어 듣기 */
    @Volatile var radioFrom: ((Set<String>) -> List<Vid>?)? = null
    private var radioBusy = false
    private var radioFor: String? = null

    fun radioChanged() {
        syncNext()
        maybeRadio()
        changed()
    }

    /**
     * 끝에서 두 곡 안쪽이면 마지막 곡과 비슷한 곡을 미리 받아 붙여 둠
     * 유튜브 믹스(그 곡으로 만든 재생목록)를 먼저, 안 되면 관련 영상(재생하려고 이미 받아 둔 정보)
     * @param force 믹스: 설정과 위치에 상관없이 바로
     */
    private fun maybeRadio(force: Boolean = false) {
        // (여기서 radio는 '비슷한 곡 이어 듣기' — 실시간 라디오를 듣는 중엔 붙이지 않음)
        if (radioBusy || Radio.isRadio(current())) return
        if (!force) {
            if (!Prefs.mRadio || repeat != 0) return
            if (order.isEmpty() || pos < order.size - 2) return
        }
        val seed = songs.getOrNull(order.lastOrNull() ?: return) ?: return
        if (radioFor == seed.id) return
        radioBusy = true
        radioFor = seed.id
        val g = gen
        val many = order.size <= 1
        val exclude = HashSet<String>().apply { songs.forEach { add(it.id); add(Match.norm(it.title)) } }
        Yt.io.execute {
            val kids = radioFrom?.invoke(exclude)
            val s = if (kids != null) null else Resolve.find(seed)
            val l = kids ?: if (s == null) emptyList() else Yt.mix(s.id).ifEmpty { try { Yt.musicRelated(Yt.info(s.id)) } catch (_: Throwable) { emptyList() } }
            main.post {
                radioBusy = false
                if (g != gen || songs.isEmpty() || radioFor != seed.id) return@post
                val have = songs.map { it.id }.toHashSet()
                s?.let { have += it.id }
                // 싫어요 한 곡·추천에서 뺀 가수는 안 붙임
                val add = Taste.filter(l).filter { have.add(it.id) }.take(if (many) 25 else 15)
                if (add.isEmpty()) {
                    wantNext = false
                    return@post
                }
                val base = songs.size
                songs.addAll(add)
                order += IntArray(add.size) { base + it }
                syncNext()
                changed()
                val pl = Hub.peek()
                if (wantNext || pl?.playbackState == Player.STATE_ENDED) {
                    wantNext = false
                    next()
                }
            }
        }
    }

    // ── 플레이어와 맞추기 ──
    private fun songAt(p: Int): Vid? = order.getOrNull(p)?.let { songs.getOrNull(it) }

    /** 다음에 틀 곡 (싫어요 한 곡은 건너뜀 — 라디오는 마지막 방송 다음이 첫 방송) */
    private fun nextPos(): Int? {
        if (order.isEmpty() || pos < 0) return null
        val wrap = repeat == 1 || Radio.isRadio(current())
        var p = pos
        for (k in order.indices) {
            p = when {
                p + 1 < order.size -> p + 1
                wrap -> 0
                else -> return null
            }
            val s = songAt(p) ?: return null
            if (Radio.isRadio(s) || !Taste.isDisliked(s)) return p
        }
        return null
    }

    private fun slot(p: Int): MediaItem = Hub.item(songs[order[p]], audioOnly = true, big = true).buildUpon().setTag(Slot(p)).build()

    /**
     * 플레이어의 '지금 곡 다음' 항목을 재생 순서에 맞춤
     * 다음 곡은 지금 곡이 재생 준비를 마친 뒤에만 붙임 (맞지 않는 항목은 바로 뺌)
     */
    private fun syncNext() {
        val pl = hooked ?: return
        val idx = pl.currentMediaItemIndex
        if (idx < 0 || pl.currentMediaItem?.localConfiguration?.tag !is Slot) return
        // 라디오: 다음 방송을 미리 붙이지 않음 (붙이면 듣지도 않는 방송을 계속 받음)
        if (Radio.isRadio(current())) {
            if (idx + 1 < pl.mediaItemCount) pl.removeMediaItems(idx + 1, pl.mediaItemCount)
            return
        }
        val n = nextPos()
        val want = n?.let { songAt(it) }
        if (idx + 1 < pl.mediaItemCount) {
            val after = pl.getMediaItemAt(idx + 1)
            val t = after.localConfiguration?.tag as? Slot
            if (want != null && t != null && t.p == n && after.mediaId == want.id) {
                if (pl.mediaItemCount > idx + 2) pl.removeMediaItems(idx + 2, pl.mediaItemCount)
                return
            }
            pl.removeMediaItems(idx + 1, pl.mediaItemCount)
        }
        if (want == null || n == null || pl.playbackState != Player.STATE_READY) return
        // 다음 곡이 차트·AI 추천 곡이면 먼저 찾아 둠 (못 찾으면 목록에서 뺌)
        if (Resolve.pending(want)) {
            val g = gen
            resolveAt(order[n]) { ok ->
                if (g != gen) return@resolveAt
                if (!ok) {
                    val k = order.indices.firstOrNull { it > pos && songs[order[it]].id == want.id }
                    if (k != null) removeAt(k) else syncNext()
                } else {
                    syncNext()
                }
            }
            return
        }
        pl.addMediaItem(slot(n))
    }

    // ── 차트·AI 추천 곡 찾기 ──
    private val waiting = HashMap<String, ArrayList<(Boolean) -> Unit>>()
    /** 급하게(지금 틀 곡으로) 찾는 중인 곡 — 미리 찾기가 늦어도 급한 건 따로 바로 찾음 */
    private val urgentRun = HashSet<String>()
    private val unfound = HashSet<String>()

    /** songs[si]가 '?노래 가수'면 유튜브 뮤직에서 찾아 바꿔 넣고 then(찾았는지) — 같은 곡을 두 번 찾지 않음 */
    private fun resolveAt(si: Int, urgent: Boolean = true, then: (Boolean) -> Unit) {
        val v = songs.getOrNull(si) ?: return then(false)
        if (!Resolve.pending(v)) return then(true)
        if (v.id in unfound) return then(false)
        Resolve.known(v)?.let { r ->
            for (i in songs.indices) if (songs[i].id == v.id) songs[i] = r
            changed()
            return then(true)
        }
        val list = waiting[v.id]
        if (list != null) {
            list += then
            if (!urgent || v.id in urgentRun) return
        } else {
            waiting[v.id] = arrayListOf(then)
        }
        if (urgent) urgentRun += v.id
        (if (urgent) Yt.fast else Yt.pre).execute {
            val r = Resolve.find(v)
            main.post {
                if (urgent) urgentRun -= v.id
                val cbs = waiting[v.id] ?: return@post
                if (r == null && !urgent && v.id in urgentRun) return@post
                waiting.remove(v.id)
                if (r != null) {
                    for (i in songs.indices) if (songs[i].id == v.id) songs[i] = r
                } else {
                    unfound += v.id
                }
                changed()
                cbs.forEach { it(r != null) }
            }
        }
    }

    // ── 미리 받기: 다음 두 곡이 차트·AI 곡이면 미리 찾고, 다음다음 곡 재생 정보도 받아 둠 ──
    // (다음 곡은 플레이어에 붙이는 순간 받음) — 넘길 때 기다리지 않게
    private val prefetchRun = Runnable { prefetch() }

    private fun prefetch() {
        if (pos < 0 || order.isEmpty() || Radio.isRadio(current())) return
        val g = gen
        for (k in 1..2) {
            val p = pos + k
            val si = when {
                p < order.size -> order[p]
                repeat == 1 -> order[p % order.size]
                else -> null
            } ?: break
            val v = songs.getOrNull(si) ?: continue
            if (Resolve.pending(v)) {
                resolveAt(si, urgent = false) { ok ->
                    if (ok && g == gen && k == 2) songs.getOrNull(si)?.takeIf { !Resolve.pending(it) }?.let { warm(it.id) }
                }
            } else if (k == 2) {
                warm(v.id)
            }
        }
    }

    private fun warm(id: String) {
        if (id.length != 11 || Yt.cached(id) != null) return
        Yt.pre.execute { try { Yt.info(id) } catch (_: Throwable) { } }
    }

    // ── 구간 반복 (A~B) ──
    var abA = -1L
        private set
    var abB = -1L
        private set
    private var abFor: String? = null

    /** a~b(ms) 사이를 되풀이 (a < 0 이면 끔) */
    fun setAb(a: Long, b: Long) {
        main.removeCallbacks(abRun)
        if (a < 0 || b <= a) {
            abA = -1
            abB = -1
            abFor = null
        } else {
            abA = a
            abB = b
            abFor = current()?.id
            hooked?.let { if (it.currentPosition !in a..b) it.seekTo(a) }
            main.post(abRun)
        }
        changed()
    }

    private val abRun = object : Runnable {
        override fun run() {
            val pl = hooked ?: return
            if (abFor == null || current()?.id != abFor) {
                setAb(-1, -1)
                return
            }
            if (pl.currentPosition >= abB) pl.seekTo(abA)
            main.postDelayed(this, 150)
        }
    }

    // ── 곡 사이 부드럽게 (시작 1.5초는 커지고 끝 3초는 작아짐) ──
    private val fadeRun = object : Runnable {
        override fun run() {
            val pl = hooked ?: return
            // 실시간 라디오는 부드럽게 켜고 끄기를 안 함 — 라디오의 '위치'는 방송 창 안의 자리라 몇 초마다 0 근처로 돌아가서,
            // 곡 시작처럼 보고 소리를 줄였다 키워 '나오다 끊기다'처럼 들렸음
            if (!Prefs.mFade || pl.isCurrentMediaItemLive || Radio.isRadio(pl.currentMediaItem?.mediaId)) {
                pl.volume = 1f
                return
            }
            val d = pl.duration
            val p = pl.currentPosition
            var v = 1f
            if (p < 1500) v = minOf(v, 0.15f + 0.85f * p / 1500f)
            if (d > 6000 && repeat != 2 && !pl.isCurrentMediaItemLive) v = minOf(v, ((d - p) / 3000f).coerceIn(0.1f, 1f))
            pl.volume = v.coerceIn(0f, 1f)
            if (pl.isPlaying) main.postDelayed(this, 100)
        }
    }

    // ── 들은 기록: 30초(짧은 곡은 절반) 넘게 들으면 한 번 ──
    private var recordedItem: MediaItem? = null
    private val listenRun = object : Runnable {
        override fun run() {
            val pl = hooked ?: return
            val m = pl.currentMediaItem
            if (m != null && m !== recordedItem && m.localConfiguration?.tag is Slot) {
                val d = pl.duration
                val need = if (d > 0) minOf(30_000L, d / 2) else 30_000L
                if (pl.currentPosition >= need) {
                    recordedItem = m
                    current()?.takeIf { it.id == m.mediaId }?.let { Plays.add(it) }
                }
            }
            if (pl.isPlaying) main.postDelayed(this, 5000)
        }
    }

    private fun onTransition(m: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            // 한 곡 반복도 다시 들은 것으로
            recordedItem = null
            return
        }
        val t = m?.localConfiguration?.tag as? Slot ?: return
        // 순서를 바꾼 뒤(셔플 등)에는 다음 곡 항목을 늘 새로 붙이므로 표가 맞음 — 안 맞으면 곡으로 찾음
        pos = when {
            songAt(t.p)?.id == m.mediaId -> t.p
            else -> order.indices.firstOrNull { songs[order[it]].id == m.mediaId } ?: pos
        }
        if (Radio.isRadio(m.mediaId)) {
            Radio.touch(m.mediaId)
            refreshShow()
        }
        songWatch()
        main.post {
            val p2 = hooked ?: return@post
            // 지나간 곡은 플레이어에서 빼서 늘 두 곡만
            val ci = p2.currentMediaItemIndex
            if (ci > 0) p2.removeMediaItems(0, ci)
            syncNext()
            maybeRadio()
        }
        changed()
    }

    /** Hub가 플레이어를 만들 때 한 번 */
    fun hook(pl: ExoPlayer) {
        hooked = pl
        pl.repeatMode = if (repeat == 2) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        pl.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = onTransition(mediaItem, reason)

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    fails = 0
                    netTries = 0
                    liveTries = 0
                    syncNext()
                    main.removeCallbacks(prefetchRun)
                    main.postDelayed(prefetchRun, 1500)
                }
                if (state == Player.STATE_ENDED && nextPos() == null && radioBusy) wantNext = true
                songWatch()
                changed()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = songWatch()

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) save()
                liveStopAt = if (isPlaying) 0L else android.os.SystemClock.elapsedRealtime()
                main.removeCallbacks(listenRun)
                main.removeCallbacks(fadeRun)
                if (isPlaying) {
                    main.postDelayed(listenRun, 5000)
                    main.post(fadeRun)
                } else if (!Prefs.mFade) {
                    pl.volume = 1f
                }
                changed()
            }

            // 재생할 수 없는 곡(지역 제한·삭제 등)은 유튜브 뮤직처럼 다음 곡으로 (주소 만료는 Hub가 먼저 새로 받음)
            // 인터넷이 잠깐 끊긴 것은 넘기지 않고 그 자리에서 다시 (연결되면 이어서)
            override fun onPlayerError(error: PlaybackException) {
                val id = pl.currentMediaItem?.mediaId ?: return
                // 라디오가 방송 창 밖으로 밀림(잠깐 끊겼다 돌아옴) → 기다리지 않고 바로 실시간 위치로
                if (Radio.isRadio(id) && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    main.post { if (hooked === pl && pl.playerError != null) liveError(pl, id, error) }
                    return
                }
                // 두 통로(기본·어린이용) 모두 유튜브가 막은 곡인지 — 인터넷 문제와 문구를 나눔
                val blocked = generateSequence<Throwable>(error) { it.cause }.take(10).any { it is Yt.Blocked }
                val net = !blocked && isNetwork(error)
                main.postDelayed({
                    if (hooked !== pl || pl.playerError == null || pl.currentMediaItem?.mediaId != id) return@postDelayed
                    if (net && netRetry(pl, id)) return@postDelayed
                    if (Radio.isRadio(id)) {
                        liveError(pl, id, error)
                        return@postDelayed
                    }
                    val n = nextPos()
                    when {
                        fails >= 2 -> {
                            fails = 0
                            notice?.invoke(
                                if (blocked) "유튜브가 이 곡들 재생을 막고 있어요. 잠시 뒤 다시 해 주세요"
                                else "재생하지 못했어요. 인터넷 연결을 확인해 주세요",
                            )
                        }
                        n == null -> notice?.invoke("이 곡은 재생할 수 없어요")
                        else -> {
                            fails++
                            notice?.invoke(if (blocked) "유튜브가 막은 곡이라 다음 곡으로 넘겼어요" else "재생할 수 없는 곡이라 다음 곡으로 넘겼어요")
                            playAt(n)
                        }
                    }
                }, 1500)
            }
        })
    }

    fun unhook() {
        hooked = null
    }

    // ── 라디오 지금 방송 (프로그램 이름·방송 시간·그림) → 플레이어 항목에 (오토·알림·잠금화면이 그대로 보여 줌) ──
    private val showTick = Runnable { refreshShow() }
    private val onShows: () -> Unit = { main.post { applyShow() } }
    private var showsHooked = false

    /** 지금 방송 편성을 필요하면 받고, 받아 둔 것으로 맞춤 — 지금 방송이 끝날 즈음 다시 */
    fun refreshShow() {
        if (!showsHooked) {
            showsHooked = true
            RadioNow.listeners += onShows
            RadioSong.listeners += onShows
        }
        main.removeCallbacks(showTick)
        val v = current() ?: return
        if (!Radio.isRadio(v) || !RadioNow.known(v.id)) return
        RadioNow.want(listOf(v.id))
        applyShow()
        val end = RadioNow.endsAt(v.id)
        val wait = if (end != null) (end - System.currentTimeMillis() + 20_000L).coerceIn(30_000L, 3 * 3_600_000L) else 180_000L
        main.postDelayed(showTick, wait)
    }

    /** 라디오를 듣는 중(재생 눌러 둠)이면 그 방송의 '지금 나오는 곡'을 봄 — 멈추거나 다른 곡이면 안 봄 */
    private fun songWatch() {
        val pl = hooked
        val v = current()
        val on = pl != null && v != null && Radio.isRadio(v) && pl.playWhenReady &&
            pl.playbackState != Player.STATE_IDLE && pl.playbackState != Player.STATE_ENDED && pl.currentMediaItem?.mediaId == v.id
        RadioSong.watch(if (on) v?.id else null)
        RadioTap.watch(if (on) v?.id else null)
    }

    /** 플레이어 항목의 제목·부제·그림을 지금 방송·지금 곡으로 (주소가 같아 다시 받지 않음 — 소리 안 끊김) */
    private fun applyShow() {
        val pl = hooked ?: return
        val v = current() ?: return
        if (!Radio.isRadio(v)) return
        val m = pl.currentMediaItem ?: return
        val lc = m.localConfiguration ?: return
        if (m.mediaId != v.id || lc.tag !is Slot) return
        val nu = Hub.radioItem(v, playing = true).buildUpon().setUri(lc.uri).setTag(lc.tag).build()
        val a = nu.mediaMetadata
        val b = m.mediaMetadata
        if (a.title == b.title && a.artist == b.artist && a.artworkUri == b.artworkUri) {
            changed()
            return
        }
        pl.replaceMediaItem(pl.currentMediaItemIndex, nu)
        PlayLog.add("라디오 지금 방송: ${a.title} · ${a.artist}")
        changed()
    }

    // ── 실시간 라디오가 멈췄을 때: 다음 방송으로 넘기지 않음 ──
    private var liveFor: String? = null
    private var liveTries = 0

    private fun liveError(pl: ExoPlayer, id: String, e: PlaybackException) {
        // 오래 멈춰 둔 사이 방송이 앞서 감 → 실시간 위치로
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            PlayLog.add("라디오 → 실시간 위치로")
            pl.seekToDefaultPosition()
            pl.prepare()
            pl.play()
            return
        }
        if (liveFor != id) {
            liveFor = id
            liveTries = 0
        }
        // 방송 주소가 바뀌었을 수 있음 → 새로 받아 두 번까지
        if (liveTries < 2) {
            liveTries++
            PlayLog.add("라디오 다시 받기 ($liveTries/2) · ${e.errorCodeName}")
            playAt(pos)
            return
        }
        notice?.invoke("이 방송은 지금 들을 수 없어요. 잠시 뒤 다시 해 주세요")
    }

    // ── 인터넷이 끊겼을 때: 다음 곡으로 넘기지 않고 그 자리에서 기다렸다가 이어서 ──
    private var netFor: String? = null
    private var netTries = 0
    private var netSince = 0L
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null

    private fun isNetwork(e: PlaybackException): Boolean {
        if (e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        ) return true
        return generateSequence<Throwable>(e) { it.cause }.take(10).any {
            it is java.net.UnknownHostException || it is java.net.SocketTimeoutException || it is java.net.ConnectException ||
                it is java.net.SocketException || it is javax.net.ssl.SSLException || it is java.net.NoRouteToHostException ||
                (it is java.io.InterruptedIOException && it !is java.nio.channels.ClosedByInterruptException)
        }
    }

    /** @return 다시 해 보기로 했으면 true (아니면 원래대로 다음 곡) */
    private fun netRetry(pl: ExoPlayer, id: String): Boolean {
        val now = System.currentTimeMillis()
        if (netFor != id || now - netSince > 10 * 60_000L) {
            netFor = id
            netTries = 0
            netSince = now
        }
        if (Net.online()) {
            // 연결은 되는데 받다가 끊김: 2·4·8초 뒤 세 번까지 그 자리부터
            if (netTries >= 3) return false
            netTries++
            val wait = 2_000L shl (netTries - 1)
            PlayLog.add("인터넷 끊김 → ${wait / 1000}초 뒤 그 자리부터 다시 ($netTries/3)")
            main.postDelayed({ resumeHere(pl, id) }, wait)
            if (netTries == 1) notice?.invoke("인터넷이 잠깐 끊겨 다시 받고 있어요")
            return true
        }
        // 인터넷이 아예 없음: 연결되면 이어서 (10분 안에)
        PlayLog.add("인터넷 없음 → 연결되면 이어서")
        notice?.invoke("인터넷이 끊겨 멈췄어요. 연결되면 이어서 들려 드릴게요")
        watchNet()
        return true
    }

    private fun resumeHere(pl: ExoPlayer, id: String) {
        if (hooked !== pl || pl.playerError == null || pl.currentMediaItem?.mediaId != id) return
        if (Radio.isRadio(id)) pl.seekToDefaultPosition()
        pl.prepare()
        pl.play()
    }

    private fun watchNet() {
        if (netCb != null) return
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                main.post {
                    unwatchNet()
                    val pl = hooked ?: return@post
                    val id = netFor ?: return@post
                    if (System.currentTimeMillis() - netSince > 10 * 60_000L) return@post
                    PlayLog.add("인터넷 다시 연결 → 이어서")
                    netTries = 0
                    resumeHere(pl, id)
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (_: Throwable) {
        }
        // 10분 지나면 그만 기다림
        main.removeCallbacks(netGiveUp)
        main.postDelayed(netGiveUp, 10 * 60_000L)
    }

    private val netGiveUp = Runnable { unwatchNet() }

    private fun unwatchNet() {
        main.removeCallbacks(netGiveUp)
        val cb = netCb ?: return
        netCb = null
        try { app.getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } catch (_: Throwable) {}
    }

    // ── 알림·잠금 화면·블루투스·오토 버튼 → 이 순서대로 ──
    private val NAV = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE,
    )

    fun sessionPlayer(pl: ExoPlayer): Player = object : ForwardingPlayer(pl) {
        // 오토 재생 화면 글자(가사·차트 순위)는 여기서만 바꿔 보여 줌
        private val seen = java.util.concurrent.CopyOnWriteArrayList<Player.Listener>()

        init {
            CarText.onChange = {
                val m = mediaMetadata
                seen.forEach { it.onMediaMetadataChanged(m) }
            }
        }

        override fun addListener(listener: Player.Listener) {
            seen.addIfAbsent(listener)
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            seen.remove(listener)
            super.removeListener(listener)
        }

        override fun getMediaMetadata(): androidx.media3.common.MediaMetadata {
            val m = super.getMediaMetadata()
            if (!CarText.on(pl.currentMediaItem?.mediaId)) return m
            val b = m.buildUpon()
            CarText.title?.let { b.setTitle(it).setDisplayTitle(it) }
            CarText.sub?.let { b.setArtist(it).setSubtitle(it) }
            return b.build()
        }

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(*NAV).build()
        override fun isCommandAvailable(command: Int): Boolean = command in NAV || super.isCommandAvailable(command)
        override fun hasNextMediaItem(): Boolean = !Mq.isEmpty()
        override fun hasPreviousMediaItem(): Boolean = !Mq.isEmpty()
        override fun seekToNext() = Mq.next()
        override fun seekToNextMediaItem() = Mq.next()
        override fun seekToPrevious() = Mq.prev()
        override fun seekToPreviousMediaItem() = Mq.prev()
        override fun getShuffleModeEnabled(): Boolean = Mq.shuffle
        override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) = Mq.setShuffle(shuffleModeEnabled)
        override fun getRepeatMode(): Int = when (Mq.repeat) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        override fun setRepeatMode(repeatMode: Int) = Mq.setRepeat(
            when (repeatMode) {
                Player.REPEAT_MODE_ALL -> 1
                Player.REPEAT_MODE_ONE -> 2
                else -> 0
            },
        )

        // 앱을 껐다 켠 뒤 블루투스 ▶: 마지막 곡을 그 자리부터
        // 라디오를 오래 멈췄다가 오토·블루투스로 다시 틀면 지금 방송으로
        override fun play() {
            if (pl.mediaItemCount == 0 && Mq.current() != null) {
                Mq.play()
            } else {
                catchUp(this)
                super.play()
            }
        }
    }

    // ── 화면에 알림 (잦은 알림은 한 번으로 모음) ──
    private val notify = Runnable { listeners.toList().forEach { it() } }

    private fun changed() {
        main.removeCallbacks(notify)
        main.post(notify)
        main.removeCallbacks(saver)
        main.postDelayed(saver, 1500)
    }

    // ── 마지막 재생 목록 기억 (앱을 다시 열면 그 곡이 작은 플레이어에) ──
    private val saver = Runnable { save() }

    private fun save() {
        if (!::app.isInitialized) return
        if (order.isEmpty()) {
            Prefs.mQueue = ""
            return
        }
        val pl = hooked
        val ms = if (pl != null && pl.currentMediaItem?.localConfiguration?.tag is Slot) pl.currentPosition else savedMs
        // 너무 길면 지금 곡 앞뒤만 (기억 파일이 무거워지지 않게)
        val from = maxOf(0, pos - 50)
        val to = minOf(order.size, pos + 250)
        val keep = (from until to).map { order[it] }
        val idxMap = HashMap<Int, Int>()
        val a = JSONArray()
        keep.forEach { si ->
            if (!idxMap.containsKey(si)) {
                idxMap[si] = a.length()
                a.put(songs[si].json())
            }
        }
        val o = JSONArray()
        keep.forEach { o.put(idxMap[it]) }
        Prefs.mQueue = JSONObject().put("s", a).put("o", o).put("p", pos - from).put("ms", ms).toString()
    }

    private fun restore() {
        if (restored) return
        restored = true
        shuffle = Prefs.mShuffle
        repeat = Prefs.mRepeat
        val q = Prefs.mQueue
        if (q.isEmpty()) return
        try {
            val j = JSONObject(q)
            val a = j.getJSONArray("s")
            val l = (0 until a.length()).map { Vid.of(a.getJSONObject(it)) ?: Vid("", "") }
            val o = j.getJSONArray("o")
            val ord = IntArray(o.length()) { o.getInt(it) }
            if (l.isEmpty() || l.any { it.id.isEmpty() } || ord.any { it !in l.indices }) return
            songs.clear()
            songs.addAll(l)
            order = ord
            pos = j.optInt("p").coerceIn(0, ord.size - 1)
            savedMs = j.optLong("ms").coerceAtLeast(0)
        } catch (_: Throwable) {
        }
    }

    /** 작은 플레이어에 보여 줄 위치 (플레이어에 아직 안 넣었으면 기억해 둔 위치) */
    fun savedPosition(): Long = savedMs
}
