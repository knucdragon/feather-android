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

    val listeners = ArrayList<() -> Unit>()
    /** 화면에 짧게 알릴 말 (곡을 넘겼을 때 등) */
    var notice: ((String) -> Unit)? = null
    /** 잇달아 재생하지 못한 곡 수 (세 곡째면 멈추고 알림) */
    private var fails = 0
    private val main = Handler(Looper.getMainLooper())
    private var hooked: ExoPlayer? = null
    private lateinit var app: Context
    private var restored = false

    fun init(c: Context) {
        app = c.applicationContext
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
    fun start(list: List<Vid>, idx: Int, shuffleOn: Boolean? = null, startMs: Long = 0) {
        if (list.isEmpty()) return
        songs.clear()
        songs.addAll(list.take(1000))
        if (shuffleOn != null) setShuffleFlag(shuffleOn)
        val first = if (idx in songs.indices) idx else if (shuffle) songs.indices.random() else 0
        order = if (shuffle) shuffled(first) else IntArray(songs.size) { it }
        radioFor = null
        playAt(order.indexOf(first), startMs)
    }

    /** 오토·블루투스에서 고른 목록: 순서만 정하고 플레이어에 넣을 첫 항목을 돌려줌 (넣는 건 재생 세션이) */
    fun prepare(list: List<Vid>, idx: Int): List<MediaItem> {
        if (list.isEmpty()) return emptyList()
        songs.clear()
        songs.addAll(list.take(1000))
        val first = idx.coerceIn(0, songs.size - 1)
        order = if (shuffle) shuffled(first) else IntArray(songs.size) { it }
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
        pos = p
        savedMs = 0
        val pl = Hub.player(app)
        Hub.manualHeight = 0
        pl.repeatMode = if (repeat == 2) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        pl.setMediaItems(listOf(slot(pos)), 0, if (startMs > 0) startMs else C.TIME_UNSET)
        pl.prepare()
        if (play) pl.play()
        changed()
        maybeRadio()
    }

    /** ▶: 멈춰 있으면 이어서, 앱을 다시 열어 플레이어가 비어 있으면 마지막 곡을 그 자리부터 */
    fun play() {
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
        pl.play()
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
            if (after != null && (after.localConfiguration?.tag as? Slot)?.p == n && after.mediaId == songAt(n)?.id) {
                pl.seekToNextMediaItem()
                pl.play()
                return
            }
        }
        playAt(n)
    }

    /** 3초 넘게 들었으면 처음으로, 아니면 앞 곡 */
    fun prev() {
        val pl = Hub.peek()
        if (pl != null && pl.mediaItemCount > 0 && pl.currentPosition > 3000) {
            pl.seekTo(0)
            return
        }
        when {
            pos > 0 -> playAt(pos - 1)
            repeat == 1 && order.isNotEmpty() -> playAt(order.size - 1)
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
        Hub.peek()?.repeatMode = if (repeat == 2) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        syncNext()
        changed()
        maybeRadio()
    }

    /** 지금 곡을 맨 앞에, 나머지는 섞음 */
    private fun shuffled(first: Int?): IntArray {
        val rest = songs.indices.filter { it != first }.shuffled()
        return (listOfNotNull(first) + rest).toIntArray()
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

    /** 다음 곡 목록에서 고른 곡으로 */
    fun jump(p: Int) {
        if (p == pos) return
        if (p == nextPos()) next() else playAt(p)
    }

    fun clear() {
        songs.clear()
        order = IntArray(0)
        pos = -1
        savedMs = 0
        Hub.stop()
        changed()
    }

    // ── 이어 듣기 (비슷한 곡) ──
    private var radioBusy = false
    private var radioFor: String? = null

    fun radioChanged() {
        syncNext()
        maybeRadio()
        changed()
    }

    /** 끝에서 두 곡 안쪽이면 마지막 곡과 비슷한 곡을 미리 받아 붙여 둠 (지금 곡 정보는 재생하려고 이미 받아 둠) */
    private fun maybeRadio() {
        if (!Prefs.mRadio || repeat != 0 || radioBusy) return
        if (order.isEmpty() || pos < order.size - 2) return
        val seed = songs.getOrNull(order.last()) ?: return
        if (radioFor == seed.id) return
        radioBusy = true
        radioFor = seed.id
        Yt.io.execute {
            val l = try { Yt.musicRelated(Yt.info(seed.id)) } catch (_: Throwable) { emptyList() }
            main.post {
                radioBusy = false
                if (songs.isEmpty() || radioFor != seed.id) return@post
                val have = songs.map { it.id }.toHashSet()
                val add = l.filter { have.add(it.id) }.take(15)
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

    private fun nextPos(): Int? = when {
        order.isEmpty() || pos < 0 -> null
        pos + 1 < order.size -> pos + 1
        repeat == 1 -> 0
        else -> null
    }

    private fun slot(p: Int): MediaItem = Hub.item(songs[order[p]], audioOnly = true).buildUpon().setTag(Slot(p)).build()

    /**
     * 플레이어의 '지금 곡 다음' 항목을 재생 순서에 맞춤
     * 다음 곡은 지금 곡이 재생 준비를 마친 뒤에만 붙임 (맞지 않는 항목은 바로 뺌)
     */
    private fun syncNext() {
        val pl = hooked ?: return
        val idx = pl.currentMediaItemIndex
        if (idx < 0 || pl.currentMediaItem?.localConfiguration?.tag !is Slot) return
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
        if (want != null && n != null && pl.playbackState == Player.STATE_READY) pl.addMediaItem(slot(n))
    }

    private fun onTransition(m: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        val t = m?.localConfiguration?.tag as? Slot ?: return
        // 순서를 바꾼 뒤(셔플 등)에는 다음 곡 항목을 늘 새로 붙이므로 표가 맞음 — 안 맞으면 곡으로 찾음
        pos = when {
            songAt(t.p)?.id == m.mediaId -> t.p
            else -> order.indices.firstOrNull { songs[order[it]].id == m.mediaId } ?: pos
        }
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
                    syncNext()
                }
                if (state == Player.STATE_ENDED && nextPos() == null && radioBusy) wantNext = true
                changed()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) save()
                changed()
            }

            // 재생할 수 없는 곡(지역 제한·삭제 등)은 유튜브 뮤직처럼 다음 곡으로 (주소 만료는 Hub가 먼저 새로 받음)
            override fun onPlayerError(error: PlaybackException) {
                val id = pl.currentMediaItem?.mediaId ?: return
                main.postDelayed({
                    if (hooked !== pl || pl.playerError == null || pl.currentMediaItem?.mediaId != id) return@postDelayed
                    val n = nextPos()
                    when {
                        fails >= 2 -> {
                            fails = 0
                            notice?.invoke("재생하지 못했어요. 인터넷 연결을 확인해 주세요")
                        }
                        n == null -> notice?.invoke("이 곡은 재생할 수 없어요")
                        else -> {
                            fails++
                            notice?.invoke("재생할 수 없는 곡이라 다음 곡으로 넘겼어요")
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

    // ── 알림·잠금 화면·블루투스·오토 버튼 → 이 순서대로 ──
    private val NAV = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE,
    )

    fun sessionPlayer(pl: ExoPlayer): Player = object : ForwardingPlayer(pl) {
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
        override fun play() {
            if (pl.mediaItemCount == 0 && Mq.current() != null) Mq.play() else super.play()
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
